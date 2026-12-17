package com.macro.mall.ai.agent;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.AsyncEdgeAction;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.macro.mall.ai.agent.node.AgentStates;
import com.macro.mall.ai.agent.node.GenerateNode;
import com.macro.mall.ai.agent.node.GuardNode;
import com.macro.mall.ai.agent.node.IntentRouterNode;
import com.macro.mall.ai.agent.node.RespondNode;
import com.macro.mall.ai.agent.node.RetrieveNode;
import com.macro.mall.ai.agent.node.VerifyNode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 客服 Graph 定义（设计 5.1 / 手册 Step 6）。
 *
 * <pre>
 * START → guard → intent_router ─┬─(faq)──────→ retrieve ─┬─有命中→ generate → verify → respond → END
 *                                │                        └─无命中→ respond
 *                                ├─(assistant)→ generate
 *                                └─(blocked/login/handoff)──────────→ respond
 * </pre>
 *
 * <p>状态对象是 {@link AgentState}，挂在 Graph 状态键 {@link AgentState#KEY} 下随图传递；
 * 身份与卡片收集器只在服务端创建，不由模型生成。
 */
@Configuration
public class AiGraphConfig {

    @Bean
    public CompiledGraph aiCustomerServiceGraph(GuardNode guard,
                                                IntentRouterNode router,
                                                RetrieveNode retrieve,
                                                GenerateNode generate,
                                                VerifyNode verify,
                                                RespondNode respond) throws Exception {
        KeyStrategyFactory keyStrategies = KeyStrategy.builder()
                .defaultStrategy(KeyStrategy.REPLACE)
                .build();
        StateGraph graph = new StateGraph("mall-ai-customer-service", keyStrategies);

        graph.addNode("guard", AsyncNodeAction.node_async(guard::apply));
        graph.addNode("intent_router", AsyncNodeAction.node_async(router::apply));
        graph.addNode("retrieve", AsyncNodeAction.node_async(retrieve::apply));
        graph.addNode("generate", AsyncNodeAction.node_async(generate::apply));
        graph.addNode("verify", AsyncNodeAction.node_async(verify::apply));
        graph.addNode("respond", AsyncNodeAction.node_async(respond::apply));

        graph.addEdge(StateGraph.START, "guard");
        graph.addEdge("guard", "intent_router");
        graph.addConditionalEdges("intent_router",
                AsyncEdgeAction.edge_async(state -> IntentRouterNode.routeOf(AgentStates.of(state))),
                Map.of("retrieve", "retrieve", "generate", "generate", "respond", "respond"));
        graph.addConditionalEdges("retrieve",
                AsyncEdgeAction.edge_async(state ->
                        AgentStates.of(state).getRetrievedDocs().isEmpty() ? "respond" : "generate"),
                Map.of("respond", "respond", "generate", "generate"));
        graph.addEdge("generate", "verify");
        graph.addEdge("verify", "respond");
        graph.addEdge("respond", StateGraph.END);
        return graph.compile();
    }

    /** SSE 流式请求的工作线程池；守护线程避免阻止 JVM 退出。 */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService aiChatExecutor() {
        AtomicInteger seq = new AtomicInteger();
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "ai-chat-worker-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        return Executors.newFixedThreadPool(8, factory);
    }
}
