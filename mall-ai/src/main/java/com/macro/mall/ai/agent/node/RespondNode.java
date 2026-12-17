package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.agent.AiEventSink;
import com.macro.mall.ai.card.ProductCard;
import com.macro.mall.ai.config.AiProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * respond 节点：按 T4 事件契约下发最终事件。
 *
 * <p>顺序：{@code message}（流式时已先发 {@code message_delta}）→ {@code product_card} 若干 →
 * {@code handoff}（如需转人工）→ {@code done}。匿名命中会员意图时只发
 * {@code login_required} → {@code done}（HTTP 200，不是 401）。
 */
@Component
@RequiredArgsConstructor
public class RespondNode {

    private static final String LOGIN_REQUIRED_MESSAGE =
            "这个问题需要登录后才能查询。登录后你的会话和这次提问都还在，不用重新问。";

    private final AiProperties aiProperties;

    public Map<String, Object> apply(OverAllState graphState) {
        AgentState state = AgentStates.of(graphState);
        AiEventSink sink = state.getSink();
        String disclosure = aiProperties.getCompliance().getAiDisclosure();

        if (state.isLoginRequired()) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("event", "login_required");
            data.put("sessionId", state.getSessionId());
            data.put("message", LOGIN_REQUIRED_MESSAGE);
            data.put("aiDisclosure", disclosure);
            sink.emit("login_required", data);
        } else {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("event", "message");
            data.put("sessionId", state.getSessionId());
            data.put("answer", state.getAnswer());
            data.put("model", aiProperties.getModel().getName());
            data.put("degraded", state.isDegraded());
            data.put("login", state.getMemberId() != null);
            data.put("streamed", state.isStreamed());
            data.put("reason", state.getReasonCode());
            data.put("aiDisclosure", disclosure);
            sink.emit("message", data);

            for (ProductCard card : state.cards()) {
                sink.emit("product_card", card);
            }
            if (state.isHandoff()) {
                Map<String, Object> handoff = new LinkedHashMap<>();
                handoff.put("event", "handoff");
                handoff.put("sessionId", state.getSessionId());
                handoff.put("reason", state.getReasonCode());
                handoff.put("message", handoffMessage(state.getReasonCode()));
                sink.emit("handoff", handoff);
            }
        }

        Map<String, Object> done = new LinkedHashMap<>();
        done.put("event", "done");
        done.put("sessionId", state.getSessionId());
        done.put("requestId", state.getRequestId());
        done.put("reason", state.getReasonCode());
        done.put("aiDisclosure", disclosure);
        sink.emit("done", done);
        return Map.of(AgentState.KEY, state);
    }

    static String handoffMessage(String reason) {
        if (reason == null) {
            return "已记录你的问题，人工客服会在服务时间内回复。";
        }
        return switch (reason) {
            case "no_retrieval_hit" -> "暂未查到可靠依据，已记录你的问题。";
            case "prompt_injection" -> "检测到不安全的请求内容，已停止自动回复。";
            default -> "已记录你的问题，人工客服会在服务时间内回复。";
        };
    }
}
