package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * verify 节点：确定性后置校验。
 *
 * <ul>
 *   <li>空回答强制兜底，避免前端出现空白气泡；</li>
 *   <li>FAQ 回答必须带至少一个检索命中的 doc_id 引用（设计 5.4），模型漏标时由服务端补上
 *       并作为增量补发——引用不能依赖模型自觉。</li>
 * </ul>
 */
@Component
public class VerifyNode {

    public Map<String, Object> apply(OverAllState graphState) {
        AgentState state = AgentStates.of(graphState);
        if (!state.isLoginRequired() && !state.isBlocked()
                && (state.getAnswer() == null || state.getAnswer().isBlank())) {
            state.setAnswer("抱歉，我暂时没法回答这个问题。");
            state.setDegraded(true);
            if ("ok".equals(state.getReasonCode())) {
                state.setReasonCode("model_error");
            }
        }
        if ("faq".equals(state.getIntent()) && !state.isHandoff()
                && state.getAnswer() != null && !state.getAnswer().isBlank()
                && state.getRetrievedDocs() != null && !state.getRetrievedDocs().isEmpty()) {
            boolean cited = false;
            for (var doc : state.getRetrievedDocs()) {
                if (state.getAnswer().contains(doc.docId())) {
                    cited = true;
                    break;
                }
            }
            if (!cited) {
                String suffix = "（来源：" + state.getRetrievedDocs().get(0).docId() + "）";
                state.appendAnswer(suffix);
                if (state.isStreamed() && state.getSink().streaming()) {
                    state.emitDelta(suffix);
                }
            }
        }
        return Map.of(AgentState.KEY, state);
    }
}
