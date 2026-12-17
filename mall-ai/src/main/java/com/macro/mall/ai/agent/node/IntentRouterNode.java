package com.macro.mall.ai.agent.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.guard.MemberIntent;
import com.macro.mall.ai.session.SessionContext;
import com.macro.mall.ai.session.SessionPolicy;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * intent_router 节点：确定性意图路由（P1 不依赖模型分类，结果可单测复现）。
 *
 * <p>路由去向：
 * <ul>
 *   <li>{@code respond}：命中 guard 拦截、匿名会员意图（{@code login_required}）、投诉/明确要求转人工；</li>
 *   <li>{@code generate}：商品导购 / 订单查询（带工具链，需要实时数据）与问候；</li>
 *   <li>{@code retrieve}：政策/规则类 FAQ（先 BM25 检索，命中再生成，无命中转人工）。</li>
 * </ul>
 * 顺序很重要：必须先判商品导购，再判 FAQ——例如「有没有蓝牙耳机推荐」若走 BM25
 * 会因「没有」这类 bigram 误命中知识条目（Python 基线已实测），不能靠检索兜底先筛。
 */
@Component
public class IntentRouterNode {

    private static final List<String> COMPLAINT_OR_TRANSFER = List.of(
            "转人工", "找人工", "人工客服", "投诉", "举报", "12315", "经理");

    private static final List<String> GREETING = List.of(
            "你好", "您好", "hi", "hello", "在吗", "谢谢", "感谢", "再见", "早上好", "晚上好");

    private static final List<String> PRODUCT_GUIDE = List.of(
            "推荐", "有货", "多少钱", "什么价", "价格", "想买", "要买", "购买", "这款",
            "这个商品", "商品", "链接", "看看", "耳机", "手机", "买");

    private static final List<String> FAQ_POLICY = List.of(
            "多久", "几天", "多少天", "时间", "规则", "门槛", "原因", "政策", "自动",
            "取消", "确认收货", "售后", "有效期", "条件", "怎么申请", "如何申请",
            "流程", "帮助", "退货", "退款", "换货");

    private static final List<String> ORDER = List.of(
            "订单", "物流", "快递", "发货", "收货", "付款", "地址", "单号");

    public Map<String, Object> apply(OverAllState graphState) {
        AgentState state = AgentStates.of(graphState);
        if (state.isBlocked()) {
            return Map.of(AgentState.KEY, state);
        }
        String msg = state.getMessage() == null ? "" : state.getMessage();
        String text = msg.toLowerCase(Locale.ROOT);

        // 用户明确拒绝推荐：本会话停止出卡，直接确定性应答，不检索、不调模型（设计 6.10）
        if (SessionPolicy.isRefusal(msg)) {
            SessionContext session = state.getSession();
            if (session != null) {
                session.markCardsRefused();
            }
            state.setIntent("refusal");
            state.setReasonCode("cards_refused");
            state.setAnswer("好的，本次会话不再主动推荐商品。你想了解什么可以直接问我。");
            return Map.of(AgentState.KEY, state);
        }

        // 指代消解：「第二个 / 就它吧」只能指向会话里真实展示过的卡片，否则走常规路由澄清
        if (SessionPolicy.hasReference(msg) && state.getSession() != null) {
            Long referenced = SessionPolicy.resolveReference(msg, state.getSession().lastCardIds());
            if (referenced != null) {
                state.setReferencedProductId(referenced);
                state.setIntent("assistant");
                return Map.of(AgentState.KEY, state);
            }
        }

        // 匿名用户问会员专属问题：直接 login_required，不检索、不调模型、不碰 portal
        if (state.getMemberId() == null && MemberIntent.requiresLogin(msg)) {
            requireLogin(state);
            return Map.of(AgentState.KEY, state);
        }
        if (containsAny(text, COMPLAINT_OR_TRANSFER)) {
            state.setIntent("handoff");
            state.setHandoff(true);
            state.setReasonCode(containsAny(text, List.of("转人工", "找人工", "人工客服")) ? "user_requested" : "complaint");
            state.setAnswer("已记录你的问题，人工客服会在服务时间内回复。");
            return Map.of(AgentState.KEY, state);
        }
        if (containsAny(text, GREETING)) {
            state.setIntent("assistant");
            return Map.of(AgentState.KEY, state);
        }
        if (containsAny(text, PRODUCT_GUIDE)) {
            state.setIntent("assistant");
            return Map.of(AgentState.KEY, state);
        }
        if (containsAny(text, FAQ_POLICY)) {
            state.setIntent("faq");
            return Map.of(AgentState.KEY, state);
        }
        if (containsAny(text, ORDER)) {
            if (state.getMemberId() == null) {
                requireLogin(state);
            } else {
                state.setIntent("assistant");
            }
            return Map.of(AgentState.KEY, state);
        }
        // 默认走 FAQ 检索：无命中由 retrieve/respond 转人工，绝不交给模型自由发挥
        state.setIntent("faq");
        return Map.of(AgentState.KEY, state);
    }

    /** 条件边：返回下一节点名（retrieve / generate / respond）。 */
    public static String routeOf(AgentState state) {
        if (state.isBlocked() || state.isLoginRequired() || "handoff".equals(state.getIntent())
                || "refusal".equals(state.getIntent())) {
            return "respond";
        }
        if ("faq".equals(state.getIntent())) {
            return "retrieve";
        }
        return "generate";
    }

    private static void requireLogin(AgentState state) {
        state.setLoginRequired(true);
        state.setIntent("login_required");
        state.setReasonCode("member_intent");
    }

    private static boolean containsAny(String text, List<String> words) {
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }
}
