package com.macro.mall.ai.controller;

import com.macro.mall.ai.auth.MemberAuth;
import com.macro.mall.ai.card.CardCollector;
import com.macro.mall.ai.card.ProductCard;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.guard.MemberIntent;
import com.macro.mall.ai.tools.OrderQueryTool;
import com.macro.mall.ai.tools.ProductQueryTool;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.common.api.CommonResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
 * <p><b>两种输出</b>：{@code POST /chat} 返回一次性 JSON（便于脚本、单测、排障）；
 * {@code POST /chat/stream} 返回 SSE（demo 页与将来小程序用）。两者走同一段业务逻辑，
 * 避免「JSON 能答、SSE 不能」的漂移。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class AiChatController {

    private final AiProperties aiProperties;

    private final ObjectProvider<ChatClient.Builder> chatClientBuilder;

    private final OrderQueryTool orderQueryTool;

    private final ProductQueryTool productQueryTool;

    /**
     * 系统提示词：把「不许编造、只用实时数据、只答自己的数据」写死在这里，而不是靠模型自觉。
     * 具体事实来自工具返回，T5 接入 Graph 后这段会随节点拆分，但约束不变。
     */
    private static final String SYSTEM_PROMPT = """
            你是 mall-swarm 商城的在线客服助手。
            规则：
            1. 订单、物流、金额、库存、优惠券等事实只能来自工具返回；工具没给的数据就说查不到，禁止编造。
            2. 价格一律使用工具返回的实时价格，不许引用记忆中的价格。
            3. 涉及订单、收货地址、手机号时，只能回答当前登录用户自己的数据。
            4. 不要承诺退款、赔付或具体发货时间；需要人工处理时，提示用户可以留下联系方式。
            5. 回答控制在 3 句话以内，先给结论，再给下一步建议。不要输出内部 id、工具名或错误码。
            6. 搜索商品时系统会自动为第一条结果出卡：回答优先介绍第一条；若推荐其他商品，先调 getProductCardData。
            7. 没有卡片数据时不要声称「已为你推荐」，也不要说「点击卡片」。
            """;

    /** 一次对话的业务结果：JSON 与 SSE 共用，避免两套逻辑。 */
    private record ChatOutcome(String sessionId,
                               Long memberId,
                               boolean loginRequired,
                               boolean degraded,
                               String answer,
                               List<ProductCard> cards,
                               String reasonCode) {
    }

    /**
     * 匿名对话入口（JSON）。会员提问会员专属问题时返回 login_required，不泄露任何业务数据。
     */
    @PostMapping("/chat")
    public CommonResult<Map<String, Object>> chat(@RequestBody @Valid ChatRequest request) {
        ChatOutcome outcome = handle(request);
        if (outcome.loginRequired()) {
            return CommonResult.success(loginRequired(outcome.sessionId()));
        }
        log.info("[ai-chat] answered, sessionId={}, memberId={}, degraded={}, cards={}",
                outcome.sessionId(), outcome.memberId(), outcome.degraded(), outcome.cards().size());
        return CommonResult.success(message(outcome, true));
    }

    /**
     * SSE 入口：推 `message` / `product_card` / `done` / `login_required` / `error` 事件。
     *
     * <p>T4 阶段 message 是一次性事件（模型一次性返回）；T5 接 Graph 后再拆成增量 delta。
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody @Valid ChatRequest request) {
        SseEmitter emitter = new SseEmitter(60_000L);
        try {
            ChatOutcome outcome = handle(request);
            if (outcome.loginRequired()) {
                emitter.send(event("login_required", loginRequired(outcome.sessionId())));
            } else {
                // SSE 里卡片走独立事件，message 不再重复携带，避免前端渲染两遍
                emitter.send(event("message", message(outcome, false)));
                for (ProductCard card : outcome.cards()) {
                    emitter.send(event("product_card", card));
                }
            }
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("event", "done");
            done.put("sessionId", outcome.sessionId());
            done.put("reason", outcome.reasonCode());
            done.put("aiDisclosure", disclosure());
            emitter.send(event("done", done));
            emitter.complete();
            log.info("[ai-chat:stream] sessionId={}, cards={}, loginRequired={}",
                    outcome.sessionId(), outcome.cards().size(), outcome.loginRequired());
        } catch (Exception e) {
            log.warn("[ai-chat:stream] failed, sessionId={}, error={}", request.sessionId(), e.toString());
            try {
                Map<String, Object> err = new LinkedHashMap<>();
                err.put("event", "error");
                err.put("message", "服务开小差了，请稍后再试。");
                err.put("aiDisclosure", disclosure());
                emitter.send(event("error", err));
            } catch (Exception ignored) {
                // 客户端已断开，无需再写
            }
            emitter.complete();
        }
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

    /** 业务主流程：JSON 与 SSE 共用。 */
    private ChatOutcome handle(ChatRequest request) {
        String sessionId = (request.sessionId() == null || request.sessionId().isBlank())
                ? "s_" + UUID.randomUUID().toString().replace("-", "")
                : request.sessionId();
        Long memberId = MemberAuth.getMemberIdOrNull();

        if (memberId == null && MemberIntent.requiresLogin(request.message())) {
            log.info("[ai-chat] anonymous member-intent, sessionId={}", sessionId);
            return new ChatOutcome(sessionId, null, true, false, null, List.of(), "member_intent");
        }
        if (!aiProperties.getModel().isEnabled()) {
            return new ChatOutcome(sessionId, memberId, false, false,
                    "（未启用模型）AI 客服已就绪；在 application-local.yml 配好 key 并把 ai.model.enabled 置为 true 即可对话。",
                    List.of(), "model_disabled");
        }

        CardCollector collector = new CardCollector(Math.max(1, aiProperties.getGuide().getMaxCards()));
        try {
            String answer = callModel(request.message(), memberId, collector);
            return new ChatOutcome(sessionId, memberId, false, false, answer, collector.snapshot(), "ok");
        } catch (Exception e) {
            log.warn("[ai-chat] model call failed, sessionId={}, error={}", sessionId, e.toString());
            return new ChatOutcome(sessionId, memberId, false, true,
                    "抱歉，我暂时没法回答这个问题。你可以换个问法，或者留下联系方式让客服联系你。",
                    List.of(), "model_error");
        }
    }

    private String callModel(String message, Long memberId, CardCollector collector) {
        ChatClient.Builder builder = chatClientBuilder.getIfAvailable();
        if (builder == null) {
            throw new IllegalStateException("ChatClient.Builder 未装配（检查 spring.ai.dashscope.api-key）");
        }
        // 身份与卡片收集器走 ToolContext：T3 实测工具执行线程与请求线程不保证一致
        Map<String, Object> toolContext = new HashMap<>();
        if (memberId != null) {
            toolContext.put(ToolContextHolder.KEY_MEMBER_ID, memberId);
        }
        String authorization = ToolContextHolder.authorizationOrNull();
        if (authorization != null && !authorization.isBlank()) {
            toolContext.put(ToolContextHolder.KEY_AUTHORIZATION, authorization);
        }
        toolContext.put(ToolContextHolder.KEY_CARD_COLLECTOR, collector);

        return builder.build().prompt()
                .system(SYSTEM_PROMPT)
                .user(message)
                .tools(orderQueryTool, productQueryTool)
                .toolContext(toolContext)
                .call()
                .content();
    }

    private Map<String, Object> message(ChatOutcome outcome, boolean includeCards) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", "message");
        data.put("sessionId", outcome.sessionId());
        data.put("answer", outcome.answer());
        data.put("model", aiProperties.getModel().getName());
        data.put("degraded", outcome.degraded());
        data.put("login", outcome.memberId() != null);
        if (includeCards) {
            data.put("cards", outcome.cards());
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

    private SseEmitter.SseEventBuilder event(String name, Object payload) {
        return SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON);
    }

    private String disclosure() {
        return aiProperties.getCompliance().getAiDisclosure();
    }

}
