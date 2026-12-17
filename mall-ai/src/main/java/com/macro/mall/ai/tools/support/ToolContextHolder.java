package com.macro.mall.ai.tools.support;

import com.macro.mall.ai.card.CardCollector;
import org.springframework.ai.chat.model.ToolContext;

/**
 * 工具调用上下文（只放身份，不放业务状态）。
 *
 * <p>为什么不把 memberId 放进工具参数：**模型能生成的参数，用户就能影响**。一旦 memberId 出现在
 * 工具签名里，提示词注入就能让模型去查别人的订单。所以身份必须从服务端上下文注入。
 *
 * <p><b>为什么有两套机制（T3 实测后修正）</b>：
 * <ol>
 *   <li>首选 Spring AI 的 {@link ToolContext}（随 prompt 传入，工具方法签名里声明即可拿到）。
 *       它是**跟着调用链走的数据**，工具在哪个线程执行都不受影响。</li>
 *   <li>{@link ThreadLocal} 只作为兜底：T3 联调发现 Spring AI 1.1.2 执行工具时**不一定在请求线程**，
 *       第一次实现只用 ThreadLocal，结果工具里 memberId 永远是 null，直接误判成「未登录」。
 *       教训：跨框架边界的身份传递不要依赖线程。</li>
 * </ol>
 *
 * <p>ThreadLocal 的清理仍在 {@link ToolContextFilter} 的 finally 里做，防线程复用串号。
 */
public final class ToolContextHolder {

    /** 放进 {@link ToolContext} 的 key，工具与 Controller 共用 */
    public static final String KEY_MEMBER_ID = "mall-ai.memberId";

    public static final String KEY_AUTHORIZATION = "mall-ai.authorization";

    /** 卡片收集器（T4）：工具出卡 → SSE 层发 product_card 事件 */
    public static final String KEY_CARD_COLLECTOR = "mall-ai.cardCollector";

    /** 工具调用审计收集器（T6）：工具计时/结果码 → ai_tool_call_log */
    public static final String KEY_TOOL_CALLS = "mall-ai.toolCalls";

    /**
     * @param memberId      已登录会员 id；匿名为 null
     * @param authorization 原始 Authorization 头（含 Bearer 前缀），用于透传给 mall-portal
     */
    public record Context(Long memberId, String authorization) {

        public boolean loggedIn() {
            return memberId != null;
        }
    }

    private static final ThreadLocal<Context> HOLDER = new ThreadLocal<>();

    private ToolContextHolder() {
    }

    public static void set(Context context) {
        HOLDER.set(context);
    }

    public static Context get() {
        Context ctx = HOLDER.get();
        return ctx == null ? new Context(null, null) : ctx;
    }

    /**
     * 工具方法里取上下文：优先用 Spring AI 传进来的 {@link ToolContext}，没有再退回 ThreadLocal。
     */
    public static Context from(ToolContext toolContext) {
        if (toolContext != null && toolContext.getContext() != null) {
            var map = toolContext.getContext();
            if (map.containsKey(KEY_MEMBER_ID) || map.containsKey(KEY_AUTHORIZATION)) {
                Object memberId = map.get(KEY_MEMBER_ID);
                Object authorization = map.get(KEY_AUTHORIZATION);
                return new Context(
                        memberId == null ? null : Long.valueOf(String.valueOf(memberId)),
                        authorization == null ? null : String.valueOf(authorization));
            }
        }
        return get();
    }

    public static Long memberIdOrNull() {
        return get().memberId();
    }

    /**
     * 取本次请求的卡片收集器；非 SSE 路径（单测 / JSON 接口）可能没有，返回 null 由调用方决定忽略。
     */
    public static CardCollector cardsOrNull(ToolContext toolContext) {
        if (toolContext == null || toolContext.getContext() == null) {
            return null;
        }
        Object value = toolContext.getContext().get(KEY_CARD_COLLECTOR);
        return value instanceof CardCollector collector ? collector : null;
    }

    /** 取本次请求的工具审计收集器；无上下文时返回 null（工具照常执行）。 */
    public static com.macro.mall.ai.audit.ToolCallCollector toolCallsOrNull(ToolContext toolContext) {
        if (toolContext == null || toolContext.getContext() == null) {
            return null;
        }
        Object value = toolContext.getContext().get(KEY_TOOL_CALLS);
        return value instanceof com.macro.mall.ai.audit.ToolCallCollector collector ? collector : null;
    }

    public static String authorizationOrNull() {
        return get().authorization();
    }

    public static boolean loggedIn() {
        return get().loggedIn();
    }

    public static void clear() {
        HOLDER.remove();
    }

}
