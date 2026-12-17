package com.macro.mall.ai.controller;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.agent.AiEventSink;
import com.macro.mall.ai.auth.MemberAuth;
import com.macro.mall.ai.card.CardCollector;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.common.api.CommonResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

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
 * 身份/Authorization 捕获进 {@link AgentState}，再把事件适配到 JSON 或 SSE。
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

    /**
     * 匿名对话入口（JSON）。会员提问会员专属问题时返回 login_required，不泄露任何业务数据。
     */
    @PostMapping("/chat")
    public CommonResult<Map<String, Object>> chat(@RequestBody @Valid ChatRequest request) {
        AgentState state = newState(request, AiEventSink.NOOP);
        try {
            aiCustomerServiceGraph.invoke(Map.of(AgentState.KEY, state));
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
                state.cards().size(), state.getReasonCode());
        return CommonResult.success(message(state, true));
    }

    /**
     * SSE 入口（T5 增量版）：正常路径先推若干 {@code message_delta}，再推 {@code message}
     * （带完整 answer 与 {@code streamed=true}，兼容只认 T4 契约的老客户端）→ {@code product_card}
     * → {@code handoff}（如需）→ {@code done}。匿名会员意图只发 {@code login_required} → {@code done}。
     *
     * <p>必须异步执行：如果在 Controller 方法返回前同步跑完模型，SseEmitter 会缓冲到方法结束才刷新，
     * 前端看到的就是一次性吐完，失去流式意义。
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody @Valid ChatRequest request) {
        SseEmitter emitter = new SseEmitter(60_000L);
        AgentState state = newState(request, sseSink(emitter));
        aiChatExecutor.execute(() -> {
            try {
                aiCustomerServiceGraph.invoke(Map.of(AgentState.KEY, state));
                emitter.complete();
                log.info("[ai-chat:stream] done, sessionId={}, cards={}, loginRequired={}, reason={}",
                        state.getSessionId(), state.cards().size(), state.isLoginRequired(), state.getReasonCode());
            } catch (Exception e) {
                log.warn("[ai-chat:stream] failed, sessionId={}, error={}", state.getSessionId(), e.toString());
                sendError(emitter);
                emitter.complete();
            }
        });
        emitter.onTimeout(emitter::complete);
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
    private AgentState newState(ChatRequest request, AiEventSink sink) {
        String sessionId = (request.sessionId() == null || request.sessionId().isBlank())
                ? "s_" + UUID.randomUUID().toString().replace("-", "")
                : request.sessionId();
        AgentState state = new AgentState();
        state.setSessionId(sessionId);
        state.setRequestId("r_" + UUID.randomUUID().toString().replace("-", ""));
        state.setMessage(request.message());
        ToolContextHolder.Context ctx = ToolContextHolder.get();
        state.setMemberId(ctx.memberId());
        state.setAuthorization(ctx.authorization());
        state.setCardCollector(new CardCollector(Math.max(1, aiProperties.getGuide().getMaxCards())));
        state.setSink(sink);
        return state;
    }

    private AiEventSink sseSink(SseEmitter emitter) {
        return new AiEventSink() {
            @Override
            public boolean streaming() {
                return true;
            }

            @Override
            public void emit(String event, Object data) {
                try {
                    emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
                } catch (Exception e) {
                    // 客户端已断开：忽略后续写入，图仍会跑完并正常释放
                    log.debug("[ai-chat:stream] client gone while sending {}: {}", event, e.toString());
                }
            }
        };
    }

    private void sendError(SseEmitter emitter) {
        try {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("event", "error");
            err.put("message", "服务开小差了，请稍后再试。");
            err.put("aiDisclosure", disclosure());
            emitter.send(SseEmitter.event().name("error").data(err, MediaType.APPLICATION_JSON));
        } catch (Exception ignored) {
            // 客户端已断开，无需再写
        }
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
            data.put("cards", state.cards());
        }
        data.put("aiDisclosure", disclosure());
        return data;
    }

    private Map<String, Object> loginRequired(String sessionId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", "login_required");
        data.put("sessionId", sessionId);
        data.put("message", "这个问题需要登录后才能查询。登录后你的会话和这次提问都还在，不用重新问。");
        data.put("aiDisclosure", disclosure());
        return data;
    }

    private String disclosure() {
        return aiProperties.getCompliance().getAiDisclosure();
    }

}
