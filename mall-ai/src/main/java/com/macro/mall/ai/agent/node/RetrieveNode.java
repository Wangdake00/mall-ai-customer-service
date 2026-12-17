package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.kb.FaqRetriever;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * retrieve 节点：FAQ bigram BM25 检索。
 *
 * <p>无命中时**不调用模型**，直接标记 handoff（T7 接留言工单），并给出确定性拒答文案，
 * 避免模型在无依据时编造政策。
 */
@Component
@RequiredArgsConstructor
public class RetrieveNode {

    private final FaqRetriever retriever;

    public Map<String, Object> apply(OverAllState graphState) {
        AgentState state = AgentStates.of(graphState);
        if (!"faq".equals(state.getIntent())) {
            return Map.of(AgentState.KEY, state);
        }
        List<FaqRetriever.Hit> hits = retriever.search(state.getMessage());
        // 跨轮追问兜底：本轮单独检索无命中时，拼上一轮用户问题再检一次（「那确认收货呢」类追问）
        if (hits.isEmpty() && state.getSession() != null) {
            String previous = state.getSession().lastUserMessage();
            if (previous != null && !previous.isBlank() && !previous.equals(state.getMessage())) {
                hits = retriever.search(previous + " " + state.getMessage());
            }
        }
        state.setRetrievedDocs(hits);
        if (hits.isEmpty()) {
            state.setHandoff(true);
            state.setReasonCode("no_retrieval_hit");
            state.setAnswer("抱歉，暂时没有查到可靠依据，为避免误导，已记录你的问题，人工客服会在服务时间内回复。");
        }
        return Map.of(AgentState.KEY, state);
    }
}
