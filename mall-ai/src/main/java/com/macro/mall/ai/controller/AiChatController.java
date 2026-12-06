package com.macro.mall.ai.controller;

import com.macro.mall.ai.auth.MemberAuth;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 客服对话入口。
 *
 * <p><b>双通道鉴权（设计 2.2）</b>：
 * <ul>
 *   <li>{@code /chat} 匿名可用——售前 FAQ 与商品导购是转化最高的场景，不允许被 401 挡死；</li>
 *   <li>{@code /session/**} 为会员路径，未登录返回 {@code login_required} 事件（HTTP 200），
 *       不是 401，前端可据此弹登录而不是报错。</li>
 * </ul>
 *
 * <p>当前是 T2 骨架：模型调用已可开关，Graph 编排、工具、卡片在 T3–T5 接入。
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
            """;

    /**
     * 匿名对话入口。会员提问会员专属问题时返回 login_required，不泄露任何业务数据。
     */
    @PostMapping("/chat")
    public CommonResult<Map<String, Object>> chat(@RequestBody @Valid ChatRequest request) {
        String sessionId = (request.sessionId() == null || request.sessionId().isBlank())
                ? "s_" + UUID.randomUUID().toString().replace("-", "")
                : request.sessionId();
        Long memberId = MemberAuth.getMemberIdOrNull();

        if (memberId == null && MemberIntent.requiresLogin(request.message())) {
            log.info("[ai-chat] anonymous member-intent, sessionId={}", sessionId);
            return CommonResult.success(loginRequired(sessionId));
        }

        boolean degraded = false;
        String answer;
        if (aiProperties.getModel().isEnabled()) {
            try {
                answer = callModel(request.message(), memberId);
            } catch (Exception e) {
                degraded = true;
                log.warn("[ai-chat] model call failed, sessionId={}, error={}", sessionId, e.toString());
                answer = "抱歉，我暂时没法回答这个问题。你可以换个问法，或者留下联系方式让客服联系你。";
            }
        } else {
            answer = "（T2 骨架）AI 客服模块与双通道鉴权已就绪；客服编排（Graph）、工具调用与商品卡片会在后续任务接入。";
        }

        log.info("[ai-chat] answered, sessionId={}, memberId={}, degraded={}", sessionId, memberId, degraded);
        return CommonResult.success(message(sessionId, memberId, answer, degraded));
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

    private String callModel(String message, Long memberId) {
        ChatClient.Builder builder = chatClientBuilder.getIfAvailable();
        if (builder == null) {
            throw new IllegalStateException("ChatClient.Builder 未装配（检查 spring.ai.dashscope.api-key）");
        }
        // 身份走 ToolContext 而不是 ThreadLocal：T3 实测工具执行线程与请求线程不保证一致
        Map<String, Object> toolContext = new HashMap<>();
        if (memberId != null) {
            toolContext.put(ToolContextHolder.KEY_MEMBER_ID, memberId);
        }
        String authorization = ToolContextHolder.authorizationOrNull();
        if (authorization != null && !authorization.isBlank()) {
            toolContext.put(ToolContextHolder.KEY_AUTHORIZATION, authorization);
        }
        return builder.build().prompt()
                .system(SYSTEM_PROMPT)
                .user(message)
                .tools(orderQueryTool, productQueryTool)
                .toolContext(toolContext)
                .call()
                .content();
    }

    private Map<String, Object> message(String sessionId, Long memberId, String answer, boolean degraded) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", "message");
        data.put("sessionId", sessionId);
        data.put("answer", answer);
        data.put("model", aiProperties.getModel().getName());
        data.put("degraded", degraded);
        data.put("login", memberId != null);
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
