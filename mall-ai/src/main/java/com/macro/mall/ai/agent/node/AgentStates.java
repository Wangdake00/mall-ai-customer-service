package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;

/** 从 Graph 状态取出 {@link AgentState}。 */
public final class AgentStates {

    private AgentStates() {
    }

    public static AgentState of(OverAllState state) {
        return state.value(AgentState.KEY, AgentState.class)
                .orElseThrow(() -> new IllegalStateException("graph state missing " + AgentState.KEY));
    }
}
