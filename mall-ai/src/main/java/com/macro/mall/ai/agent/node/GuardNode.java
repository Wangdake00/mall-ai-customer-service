package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.guard.PromptInjection;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * guard 节点：输入安全门禁（提示词注入 / SQL 注入式文本）。
 *
 * <p>命中即停止自动回复并转人工，不把风险输入交给模型。规则与 Python {@code guard.py} 一致。
 */
@Component
public class GuardNode {

    public Map<String, Object> apply(OverAllState graphState) {
        AgentState state = AgentStates.of(graphState);
        if (PromptInjection.detected(state.getMessage())) {
            state.setBlocked(true);
            state.setIntent("blocked");
            state.setReasonCode("prompt_injection");
            state.setHandoff(true);
            state.setAnswer("检测到不安全的请求内容，已停止自动回复。");
        }
        return Map.of(AgentState.KEY, state);
    }
}
