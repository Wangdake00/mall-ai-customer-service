package com.macro.mall.ai.controller;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.agent.AiEventSink;
import com.macro.mall.ai.audit.ToolAuditService;
import com.macro.mall.ai.auth.MemberAuth;
import com.macro.mall.ai.card.CardCollector;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.session.SessionContext;
import com.macro.mall.ai.session.SessionService;
import com.macro.mall.ai.stream.SseChannel;
import com.macro.mall.ai.stream.SseFrame;
import com.macro.mall.ai.stream.SseStreamHub;
import com.macro.mall.ai.stream.StreamSubscription;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.common.api.CommonResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 客服对话入口。
 *
 * <p><b>双通道鉴权（设计 2.2）</b>：
 * <ul>
 *   <li>{@code /chat}、{@code /chat/stream} 匿名可用——售前 FAQ 与商品导购是转化最高的场景；</li>
 *   <li>{@code /session/**} 为会员路径，未登录返回 {@code login_required} 事件（HTTP 200），
 *       不是 401，前端可据此弹登录而不是报错。</li>
 * </ul>
 *
 * <p><b>编排（T5）</b>：两个入口共用 {@link CompiledGraph}（guard → intent_router →
 * retrieve/generate → verify → respond），业务逻辑全部在节点里；Controller 只负责把请求线程的
 * 身份/Authorization 捕获进 {@link AgentState}、载入跨轮会话，再把事件适配到 JSON 或 SSE。
 *
 * <p><b>断线续传（T5 遗留）</b>：SSE 帧带 {@code id: <streamId>-<seq>} 并记录在
 * {@link SseStreamHub}；带 {@code Last-Event-ID} 重连（POST body 仍需带同一 sessionId/message）
 * 只补发缺失帧，若流仍在进行则继续订阅后续帧，不重跑模型。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class AiChatController {

    private static final String ERROR_FALLBACK =
            "抱歉，我暂时没法回答这个问题。你可以换个问法，或者留下联系方式让客服联系你。";

    private final AiProperties aiProperties;

    private final CompiledGraph aiCustomerServiceGraph;

    private final ExecutorService aiChatExecutor;

    private final SessionService sessionService;

    private final SseStreamHub streamHub;

    private final ToolAuditService toolAuditService;

    /**
     * 匿名对话入口（JSON）。会员提问会员专属问题时返回 login_required，不泄露任何业务数据。
     */
    @PostMapping("/chat")
    public CommonResult<Map<String, Object>> chat(@RequestBody @Valid ChatRequest request) {
        AgentState state = newState(request, resolveSessionId(request.sessionId()), AiEventSink.NOOP);
        try {
            aiCustomerServiceGraph.invoke(Map.of(AgentState.KEY, state));
            toolAuditService.recordTurn(state.getRequestId(), state.getSessionId(), state.getMemberId(),
                    state.getAnswer(), state.getToolCalls());
        } catch (Exception e) {
            log.warn("[ai-chat] graph failed, sessionId={}, error={}", state.getSessionId(), e.toString());
            state.setDegraded(true);
            state.setReasonCode("model_error");
            state.setAnswer(ERROR_FALLBACK);
        }
        if (state.isLoginRequired()) {
            return CommonResult.success(loginRequired(state.getSessionId()));
        }
        log.info("[ai-chat] answered, sessionId={}, memberId={}, degraded={}, cards={}, reason={}",
                state.getSessionId(), state.getMemberId(), state.isDegraded(),
                state.getEmittedCards().size(), state.getReasonCode());
        return CommonResult.success(message(state, true));
    }

    /**
     * SSE 入口（增量版）。正常路径先推若干 {@code message_delta}，再推 {@code message}
     * （带完整 answer 与 {@code streamed=true}，兼容只认 T4 契约的老客户端）→ {@code product_card}
     * → {@code handoff}（如需）→ {@code done}。匿名会员意图只发 {@code login_required} → {@code done}。
     *
     * <p>必须异步执行：如果在 Controller 方法返回前同步跑完模型，SseEmitter 会缓冲到方法结束才刷新，
     * 前端看到的就是一次性吐完，失去流式意义。
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody @Valid ChatRequest request,
                             @RequestHeader(value = "Last-Event-ID", required = false) String lastEventIdHeader,
                             @RequestParam(value = "lastEventId", required = false) String lastEventIdParam) {
        String lastEventId = firstNonBlank(lastEventIdHeader, lastEventIdParam);
        if (lastEventId != null) {
            return resumeStream(lastEventId);
        }

        String sessionId = resolveSessionId(request.sessionId());
        SseChannel channel = streamHub.open(sessionId);
        SseEmitter emitter = new SseEmitter(60_000L);
        AtomicBoolean finished = new AtomicBoolean(false);
        AtomicReference<StreamSubscription> subscription = new AtomicReference<>(StreamSubscription.NONE);
        StreamSubscription sub = channel.subscribe(0,
                frame -> sendFrame(emitter, frame),
                () -> completeEmitter(emitter, finished));
        subscription.set(sub);
        emitter.onTimeout(() -> {
            subscription.get().close();
            completeEmitter(emitter, finished);
        });
        emitter.onError(e -> subscription.get().close());
        emitter.onCompletion(() -> subscription.get().close());

        AgentState state = newState(request, sessionId, sseSink(channel));
        aiChatExecutor.execute(() -> {
            try {
                aiCustomerServiceGraph.invoke(Map.of(AgentState.KEY, state));
                toolAuditService.recordTurn(state.getRequestId(), state.getSessionId(), state.getMemberId(),
                        state.getAnswer(), state.getToolCalls());
                log.info("[ai-chat:stream] done, sessionId={}, cards={}, suppressed={}, loginRequired={}, reason={}",
                        state.getSessionId(), state.getEmittedCards().size(), state.isCardsSuppressed(),
                        state.isLoginRequired(), state.getReasonCode());
            } catch (Exception e) {
                log.warn("[ai-chat:stream] failed, sessionId={}, error={}", state.getSessionId(), e.toString());
                channel.publish("error", errorPayload("服务开小差了，请稍后再试。"));
            } finally {
                // 即使客户端已断开，通道仍记录完所有帧，供 Last-Event-ID 重连补发
                channel.complete();
            }
        });
        return emitter;
    }

    /**
     * 带 Last-Event-ID 重连：只回放 seq 更大的帧；流还在跑则继续订阅。
     * 过期的续传标识不重跑模型，明确告知过期；请求 body 仍要带同一 sessionId/message（@Valid 校验）。
     */
    private SseEmitter resumeStream(String lastEventId) {
        SseEmitter emitter = new SseEmitter(60_000L);
        AtomicBoolean finished = new AtomicBoolean(false);
        AtomicReference<StreamSubscription> subscription = new AtomicReference<>(StreamSubscription.NONE);
        var resumed = streamHub.resume(lastEventId,
                frame -> sendFrame(emitter, frame),
                () -> completeEmitter(emitter, finished));
        if (resumed.isEmpty()) {
            try {
                emitter.send(SseEmitter.event().name("error").data(
                        errorPayload("续传标识已过期，请重新发送问题。"), MediaType.APPLICATION_JSON));
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("event", "done");
                done.put("reason", "resume_expired");
                done.put("aiDisclosure", disclosure());
                emitter.send(SseEmitter.event().name("done").data(done, MediaType.APPLICATION_JSON));
            } catch (Exception e) {
                log.debug("[ai-chat:stream] resume-expired send failed: {}", e.toString());
            }
            completeEmitter(emitter, finished);
            return emitter;
        }
        subscription.set(resumed.get());
        emitter.onTimeout(() -> {
            subscription.get().close();
            completeEmitter(emitter, finished);
        });
        emitter.onError(e -> subscription.get().close());
        emitter.onCompletion(() -> subscription.get().close());
        log.info("[ai-chat:stream] resume, lastEventId={}", lastEventId);
        return emitter;
    }

    /**
     * 会员身份自检接口（会员路径）。未登录返回 login_required 事件而非 401。
     */
    @GetMapping("/session/me")
    public CommonResult<Map<String, Object>> me() {
        Long memberId = MemberAuth.getMemberIdOrNull();
        if (memberId == null) {
            return CommonResult.success(loginRequired(null));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", "member_ok");
        data.put("memberId", memberId);
        data.put("aiDisclosure", disclosure());
        return CommonResult.success(data);
    }

    /**
     * 在请求线程组装初始状态：身份与原始 Authorization 必须在切到工作线程前捕获——
     * ToolContextFilter 的 ThreadLocal 不会跟到 ai-chat-worker 线程。
     */
    private AgentState newState(ChatRequest request, String sessionId, AiEventSink sink) {
        AgentState state = new AgentState();
        state.setSessionId(sessionId);
        state.setRequestId("r_" + UUID.randomUUID().toString().replace("-", ""));
        state.setMessage(request.message());
        ToolContextHolder.Context ctx = ToolContextHolder.get();
        state.setMemberId(ctx.memberId());
        state.setAuthorization(ctx.authorization());
        state.setCardCollector(new CardCollector(Math.max(1, aiProperties.getGuide().getMaxCards())));
        state.setSink(sink);
        // 跨轮会话：同一 sessionId + 同一会员（匿名首次登录可绑定）拿到同一上下文
        SessionContext session = sessionService.open(sessionId, ctx.memberId());
        state.setSession(session);
        return state;
    }

    private String resolveSessionId(String raw) {
        return (raw == null || raw.isBlank())
                ? "s_" + UUID.randomUUID().toString().replace("-", "")
                : raw;
    }

    private AiEventSink sseSink(SseChannel channel) {
        return new AiEventSink() {
            @Override
            public boolean streaming() {
                return true;
            }

            @Override
            public void emit(String event, Object data) {
                // 记录与发送解耦：客户端断开也继续记录帧，重连可补发
                channel.publish(event, data);
            }
        };
    }

    private void sendFrame(SseEmitter emitter, SseFrame frame) {
        try {
            emitter.send(SseEmitter.event()
                    .id(frame.id())
                    .name(frame.event())
                    .data(frame.data(), MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            // 抛出给 SseChannel：移除失效订阅者，但通道继续记录后续帧（供重连）
            throw new IllegalStateException("sse send failed: " + e, e);
        }
    }

    private void completeEmitter(SseEmitter emitter, AtomicBoolean finished) {
        if (finished.compareAndSet(false, true)) {
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 已经结束/断开
            }
        }
    }

    private Map<String, Object> errorPayload(String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", "error");
        data.put("message", message);
        data.put("aiDisclosure", disclosure());
        return data;
    }

    private Map<String, Object> message(AgentState state, boolean includeCards) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", "message");
        data.put("sessionId", state.getSessionId());
        data.put("answer", state.getAnswer());
        data.put("model", aiProperties.getModel().getName());
        data.put("degraded", state.isDegraded());
        data.put("login", state.getMemberId() != null);
        data.put("streamed", state.isStreamed());
        data.put("reason", state.getReasonCode());
        if (includeCards) {
            data.put("cards", state.getEmittedCards());
        }
        data.put("aiDisclosure", disclosure());
        return data;
    }

    private Map<String, Object> loginRequired(String sessionId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", "login_required");
        data.put("sessionId", sessionId);
        data.put("reason", "member_intent");
        data.put("message", "这个问题需要登录后才能查询。登录后你的会话和这次提问都还在，不用重新问。");
        data.put("aiDisclosure", disclosure());
        return data;
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        if (b != null && !b.isBlank()) {
            return b.trim();
        }
        return null;
    }

    private String disclosure() {
        return aiProperties.getCompliance().getAiDisclosure();
    }

}
