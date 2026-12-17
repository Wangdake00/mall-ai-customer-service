package com.macro.mall.ai.agent;

import com.macro.mall.ai.card.CardCollector;
import com.macro.mall.ai.card.ProductCard;
import com.macro.mall.ai.kb.FaqRetriever;
import com.macro.mall.ai.session.SessionContext;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * 单轮对话状态（随 Graph 节点传递）。
 *
 * <p>与 Python 参考实现 {@code app/state.py} 的字段对应：sessionId / requestId / message /
 * memberId / intent / retrievedDocs / answer / handoffReason 等；身份与卡片收集器**只来自服务端**，
 * 不由模型生成。状态对象挂在 Graph 的 {@link #KEY} 键下，节点原地更新并返回同一引用。
 */
@Getter
@Setter
public class AgentState {

    /** Graph 状态里的键名 */
    public static final String KEY = "mallAiAgentState";

    private String sessionId;
    private String requestId;
    private String message;

    /** 服务端从 JWT 解析的会员 id；匿名为 null */
    private Long memberId;
    /** 原始 Authorization 头（含 Bearer），用于透传 portal，绝不进模型上下文 */
    private String authorization;

    private boolean loginRequired;
    private boolean blocked;
    /** faq / assistant / login_required / blocked */
    private String intent = "unknown";

    private List<FaqRetriever.Hit> retrievedDocs = List.of();

    private String answer = "";
    /** 是否已经通过 message_delta 增量下发了 answer */
    private boolean streamed;
    private boolean degraded;
    private boolean handoff;
    /** ok / member_intent / no_retrieval_hit / prompt_injection / model_disabled / model_error / complaint */
    private String reasonCode = "ok";

    private AiEventSink sink = AiEventSink.NOOP;
    private CardCollector cardCollector;

    /** 跨轮会话上下文（Controller 在请求线程注入；单测可为 null） */
    private SessionContext session;

    /** 指代消解结果：「第二个 / 就它吧」解析出的商品 id（仅来自会话已展示卡片） */
    private Long referencedProductId;

    /** 本轮卡片被会话级频控拦截（用于测试与日志，不改变事件契约） */
    private boolean cardsSuppressed;

    /** 通过频控后实际下发的卡片（JSON /chat 与 SSE 共用同一份判定结果） */
    private List<ProductCard> emittedCards = List.of();

    /** 本轮工具调用轨迹（T6 审计与口头执行检测） */
    private com.macro.mall.ai.audit.ToolCallCollector toolCalls;

    private final long createdAt = System.currentTimeMillis();

    public void appendAnswer(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return;
        }
        this.answer = (this.answer == null ? "" : this.answer) + chunk;
    }

    /** 增量下发一段文本（SSE 的 message_delta 事件）。 */
    public void emitDelta(String chunk) {
        if (chunk == null || chunk.isEmpty() || sink == null) {
            return;
        }
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("event", "message_delta");
        data.put("sessionId", sessionId);
        data.put("requestId", requestId);
        data.put("delta", chunk);
        sink.emit("message_delta", data);
    }

    public List<ProductCard> cards() {
        return cardCollector == null ? List.of() : cardCollector.snapshot();
    }

    public List<String> citations() {
        List<String> ids = new ArrayList<>();
        if (retrievedDocs == null) {
            return ids;
        }
        for (FaqRetriever.Hit h : retrievedDocs) {
            if (answer != null && answer.contains(h.docId())) {
                ids.add(h.docId());
            }
        }
        return ids;
    }
}
