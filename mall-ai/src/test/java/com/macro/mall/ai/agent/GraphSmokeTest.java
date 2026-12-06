package com.macro.mall.ai.agent;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 遗留项的补验：Spring AI Alibaba 的 Graph 能否在 Boot 3.5.14 上真的编译并跑起来。
 *
 * <p>P0 只验证了 {@code ChatClient} + {@code @Tool}，Graph 没验。如果 Graph 在 1.1.2.2
 * + Boot 3.5.14 下不可用，T5 的阶段编排就得退回「自研显式循环」。所以这里用最小图
 * （START → 一个节点 → END）把它钉死：能编译、能执行、能取到节点写入的状态。
 *
 * <p>注意：本模块与全仓默认 {@code skipTests=true}，跑它要显式 {@code -DskipTests=false}：
 * {@code mvn -pl mall-ai test -DskipTests=false -Dtest=GraphSmokeTest}
 */
class GraphSmokeTest {

    @Test
    void minimalGraphCompilesAndRuns() throws Exception {
        KeyStrategyFactory keyStrategies = KeyStrategy.builder()
                .defaultStrategy(KeyStrategy.REPLACE)
                .build();

        StateGraph graph = new StateGraph("p1-smoke", keyStrategies);
        graph.addNode("guard", AsyncNodeAction.node_async(
                state -> Map.of("answer", "ok-from-guard", "input", state.value("input", ""))));
        graph.addEdge(StateGraph.START, "guard");
        graph.addEdge("guard", StateGraph.END);

        CompiledGraph compiled = graph.compile();
        Optional<OverAllState> result = compiled.invoke(Map.of("input", "hi"));

        assertTrue(result.isPresent(), "图执行应返回状态");
        assertEquals("ok-from-guard", result.get().value("answer", String.class).orElse(null));
        assertEquals("hi", result.get().value("input", String.class).orElse(null));
    }

}
