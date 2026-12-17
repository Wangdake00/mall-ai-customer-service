package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.audit.ToolCallCollector;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.kb.FaqRetriever;
import com.macro.mall.ai.tools.OrderQueryTool;
import com.macro.mall.ai.tools.ProductQueryTool;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClient.ChatClientRequestSpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * generate 节点：调用模型生成回答，SSE 场景下按 token 增量下发 {@code message_delta}。
 *
 * <p>两种生成模式：
 * <ul>
 *   <li><b>FAQ</b>：只把 BM25 命中的知识条目放进 system prompt，不挂工具；答案必须引用 doc_id；
 *       模型关闭时退化为「返回首条命中原文 + 来源」，保证无 key 也能做 L1 功能验收。</li>
 *   <li><b>assistant</b>：沿用 T3 的只读工具（订单 / 商品）与 ToolContext 身份透传；出卡仍由服务端
 *       确定性收集，不依赖模型自觉。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GenerateNode {

    private static final String FAQ_SYSTEM_PROMPT = """
            你是 mall-swarm 商城的在线客服助手。
            规则：
            1. 只能根据【知识库】内容回答，不得使用知识库之外的事实；知识库没有的就说查不到。
            2. 回答控制在 3 句话以内，先给结论。
            3. 回答末尾必须用（来源：doc_id）标注引用，doc_id 只能来自知识库。
            4. 不要承诺退款、赔付或具体到货时间，不要输出内部技术字段。
            5. 知识库是演示/运营语料，不得扩写或编造政策细节。
            【知识库】
            """;

    private static final String ASSISTANT_SYSTEM_PROMPT = """
            你是 mall-swarm 商城的在线客服助手。
            规则：
            1. 订单、物流、金额、库存、优惠券等事实只能来自工具返回；工具没给的数据就说查不到，禁止编造。
            2. 价格一律使用工具返回的实时价格，不许引用记忆中的价格。
            3. 涉及订单、收货地址、手机号时，只能回答当前登录用户自己的数据。
            4. 不要承诺退款、赔付或具体发货时间；需要人工处理时，提示用户可以留下联系方式。
            5. 回答控制在 3 句话以内，先给结论，再给下一步建议。不要输出内部 id、工具名或错误码。
            6. 搜索商品时系统会自动为第一条结果出卡：回答优先介绍第一条；若推荐其他商品，先调 getProductCardData。
            7. 没有卡片数据时不要声称「已为你推荐」，也不要说「点击卡片」。
            """;

    private static final String FALLBACK_ANSWER =
            "抱歉，我暂时没法回答这个问题。你可以换个问法，或者留下联系方式让客服联系你。";

    private final ObjectProvider<ChatClient.Builder> chatClientBuilder;
    private final OrderQueryTool orderQueryTool;
    private final ProductQueryTool productQueryTool;
    private final AiProperties aiProperties;

    public Map<String, Object> apply(OverAllState graphState) {
        AgentState state = AgentStates.of(graphState);
        if ("faq".equals(state.getIntent())) {
            generateFaq(state);
        } else {
            generateAssistant(state);
        }
        return Map.of(AgentState.KEY, state);
    }

    private void generateFaq(AgentState state) {
        if (!aiProperties.getModel().isEnabled()) {
            FaqRetriever.Hit top = state.getRetrievedDocs().get(0);
            String answer = top.content() + "（来源：" + top.docId() + "）";
            state.setAnswer(answer);
            state.setStreamed(false);
            state.setReasonCode("ok");
            return;
        }
        String context = FaqRetriever.formatContext(state.getRetrievedDocs());
        streamModel(state, FAQ_SYSTEM_PROMPT + "\n" + context, null);
    }

    private void generateAssistant(AgentState state) {
        if (!aiProperties.getModel().isEnabled()) {
            state.setAnswer("（未启用模型）AI 客服已就绪；在 application-local.yml 配好 key 并把 ai.model.enabled 置为 true 即可对话。");
            state.setReasonCode("model_disabled");
            state.setStreamed(false);
            return;
        }
        // 身份与卡片收集器走 ToolContext（T3 实测：工具执行线程与请求线程不保证一致）
        Map<String, Object> toolContext = new HashMap<>();
        // 工具调用审计（T6）：实际执行的工具才被记录，用于「口头成功」检测
        ToolCallCollector toolCalls = new ToolCallCollector();
        state.setToolCalls(toolCalls);
        toolContext.put(ToolContextHolder.KEY_TOOL_CALLS, toolCalls);
        if (state.getMemberId() != null) {
            toolContext.put(ToolContextHolder.KEY_MEMBER_ID, state.getMemberId());
        }
        if (state.getAuthorization() != null && !state.getAuthorization().isBlank()) {
            toolContext.put(ToolContextHolder.KEY_AUTHORIZATION, state.getAuthorization());
        }
        if (state.getCardCollector() != null) {
            toolContext.put(ToolContextHolder.KEY_CARD_COLLECTOR, state.getCardCollector());
        }
        // 跨轮上下文：最近对话注入 system prompt；指代到的商品单列约束，价格仍须工具实时取
        String contextSuffix = buildContextSuffix(state);
        streamModel(state, ASSISTANT_SYSTEM_PROMPT + contextSuffix, toolContext);
    }

    /**
     * 最近对话 + 指代商品 → prompt 末尾上下文。只注入会话历史文本，不注入任何 token / memberId。
     */
    private String buildContextSuffix(AgentState state) {
        StringBuilder sb = new StringBuilder();
        if (state.getSession() != null) {
            var lines = state.getSession().historyLines(3, 200);
            if (!lines.isEmpty()) {
                sb.append("\n【最近对话】（仅用于理解指代与延续话题，不能作为事实依据）\n");
                sb.append(String.join("\n", lines)).append('\n');
            }
        }
        if (state.getReferencedProductId() != null) {
            sb.append("【当前指代】用户指代的是本会话已展示商品 productId=")
                    .append(state.getReferencedProductId())
                    .append("；回答必须基于工具返回的实时信息，不要编造价格或库存。\n");
        }
        return sb.toString();
    }

    private void streamModel(AgentState state, String systemPrompt, Map<String, Object> toolContext) {
        if (chatClientBuilder == null) {
            fail(state, null);
            return;
        }
        ChatClient.Builder builder = chatClientBuilder.getIfAvailable();
        if (builder == null) {
            fail(state, null);
            return;
        }
        StringBuilder buf = new StringBuilder();
        try {
            ChatClientRequestSpec spec = builder.build().prompt()
                    .system(systemPrompt)
                    .user(state.getMessage());
            if (toolContext != null) {
                spec = spec.tools(orderQueryTool, productQueryTool).toolContext(toolContext);
            }
            Flux<String> flux = spec.stream().content();
            flux.doOnNext(chunk -> {
                if (chunk == null || chunk.isEmpty()) {
                    return;
                }
                buf.append(chunk);
                if (state.getSink().streaming()) {
                    state.emitDelta(chunk);
                    state.setStreamed(true);
                }
            }).blockLast(Duration.ofSeconds(45));
            if (buf.length() == 0) {
                fail(state, null);
                return;
            }
            state.setAnswer(buf.toString());
            state.setReasonCode("ok");
        } catch (Exception e) {
            log.warn("[ai-generate] model call failed, sessionId={}, intent={}, error={}",
                    state.getSessionId(), state.getIntent(), e.toString());
            fail(state, buf);
        }
    }

    /**
     * 模型失败降级：已有部分输出时保留它并追加中断提示；完全没输出时给整段兜底话术。
     * 绝不把异常抛给 Controller——一次模型 5xx 不能变成整轮 500。
     */
    private void fail(AgentState state, StringBuilder partial) {
        state.setDegraded(true);
        state.setReasonCode("model_error");
        if (partial == null || partial.length() == 0) {
            state.setAnswer(FALLBACK_ANSWER);
            state.setStreamed(false);
            return;
        }
        String tail = "\n（回答中断，请稍后再试）";
        state.setAnswer(partial.toString());
        state.appendAnswer(tail);
        if (state.getSink().streaming()) {
            state.emitDelta(tail);
            state.setStreamed(true);
        }
    }
}
