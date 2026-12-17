package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.agent.AiEventSink;
import com.macro.mall.ai.card.ProductCard;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.handoff.HandoffDigest;
import com.macro.mall.ai.handoff.HandoffResult;
import com.macro.mall.ai.handoff.HandoffService;
import com.macro.mall.ai.session.SessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * respond 节点：按 T4 事件契约下发最终事件。
 *
 * <p>顺序：{@code message}（流式时已先发 {@code message_delta}）→ {@code product_card} 若干 →
 * {@code handoff}（如需转人工）→ {@code done}。匿名命中会员意图时只发
 * {@code login_required} → {@code done}（HTTP 200，不是 401）。
 *
 * <p><b>转人工（T7）</b>：需要 handoff 时先经 {@link HandoffService} 生成/复用留言工单，
 * 把 answer 替换为 bot-only 话术（含工单号，不出现"正在为您转接人工"），并在 handoff 事件里
 * 下发 {@code ticket_id / eta / query_url}。
 */
@Component
@RequiredArgsConstructor
public class RespondNode {

    private static final String LOGIN_REQUIRED_MESSAGE =
            "这个问题需要登录后才能查询。登录后你的会话和这次提问都还在，不用重新问。";

    private final AiProperties aiProperties;

    private final SessionService sessionService;

    private final HandoffService handoffService;

    public Map<String, Object> apply(OverAllState graphState) {
        AgentState state = AgentStates.of(graphState);
        AiEventSink sink = state.getSink();
        String disclosure = aiProperties.getCompliance().getAiDisclosure();
        List<ProductCard> emittedCards = List.of();
        String recordedAssistant;

        if (state.isLoginRequired()) {
            recordedAssistant = LOGIN_REQUIRED_MESSAGE;
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("event", "login_required");
            data.put("sessionId", state.getSessionId());
            data.put("message", LOGIN_REQUIRED_MESSAGE);
            data.put("aiDisclosure", disclosure);
            sink.emit("login_required", data);
        } else {
            HandoffResult handoffResult = null;
            if (state.isHandoff()) {
                Map<String, Object> digest = HandoffDigest.build(state, state.getReasonCode());
                handoffResult = handoffService.handoff(state.getMemberId(), state.getSessionId(),
                        state.getReasonCode(), digest, state.getSession());
                if (!state.isStreamed()) {
                    state.setAnswer(handoffResult.message());
                }
            }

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
            recordedAssistant = state.getAnswer();
            sink.emit("message", data);

            // 会话级卡片频控（设计 6.10）：拒绝后永不出卡；累计 ≤3 次；超出后仅明确问商品才出卡
            List<ProductCard> cards = state.cards();
            if (!cards.isEmpty()) {
                if (sessionService.cardsAllowed(state.getSession(), state.getMessage())) {
                    emittedCards = cards;
                } else {
                    state.setCardsSuppressed(true);
                }
            }
            for (ProductCard card : emittedCards) {
                sink.emit("product_card", card);
            }
            state.setEmittedCards(emittedCards);
            if (handoffResult != null) {
                Map<String, Object> handoff = new LinkedHashMap<>();
                handoff.put("event", "handoff");
                handoff.put("sessionId", state.getSessionId());
                handoff.put("reason", state.getReasonCode());
                handoff.put("message", handoffResult.message());
                handoff.put("ticket_id", handoffResult.ticketId());
                handoff.put("eta", handoffResult.eta());
                handoff.put("query_url", handoffResult.queryUrl());
                handoff.put("status", HandoffService.STATUS_OPEN);
                handoff.put("reused", handoffResult.reused());
                handoff.put("aiDisclosure", disclosure);
                sink.emit("handoff", handoff);
            }
        }

        // 记录跨轮上下文（只有被服务端跟踪的会话生效；被隔离的临时上下文写不进去）
        List<Long> emittedIds = emittedCards.stream().map(ProductCard::productId).toList();
        sessionService.finishTurn(state.getSession(), state.getMessage(), recordedAssistant,
                state.getIntent(), emittedIds, state.isHandoff());

        Map<String, Object> done = new LinkedHashMap<>();
        done.put("event", "done");
        done.put("sessionId", state.getSessionId());
        done.put("requestId", state.getRequestId());
        done.put("reason", state.getReasonCode());
        done.put("aiDisclosure", disclosure);
        sink.emit("done", done);
        return Map.of(AgentState.KEY, state);
    }
}
