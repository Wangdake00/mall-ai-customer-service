package com.macro.mall.ai.guard;

import java.util.List;
import java.util.Locale;

/**
 * 会员专属意图的粗判。
 *
 * <p>P1 的正式做法是在 Graph 里由模型做意图路由；这里只提供一层**确定性兜底**：
 * 用户问的是「我的订单 / 我的优惠券 / 退款进度」这类必须登录才能查的东西时，
 * 匿名请求直接返回 {@code login_required}，既不发 401，也不让模型凭空编造订单状态。
 *
 * <p>词表刻意保守：宁可漏判（走正常 FAQ 回答），不可误判（把售前导购拦在登录墙后）。
 */
public final class MemberIntent {

    private static final List<String> MEMBER_KEYWORDS = List.of(
            "我的订单", "订单状态", "订单号", "查订单", "物流", "快递到哪", "发货了",
            "退款进度", "退货进度", "我的优惠券", "我的积分", "我的地址", "收货地址"
    );

    private MemberIntent() {
    }

    /**
     * @return true 表示这条问题需要会员身份才能回答
     */
    public static boolean requiresLogin(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        String text = message.toLowerCase(Locale.ROOT);
        return MEMBER_KEYWORDS.stream().anyMatch(text::contains);
    }

}
