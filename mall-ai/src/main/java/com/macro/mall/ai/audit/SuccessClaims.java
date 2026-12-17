package com.macro.mall.ai.audit;

import java.util.List;
import java.util.Locale;

/**
 * 「声称成功」话术检测（口头执行 / 话术幻觉）。
 *
 * <p>背景：模型可能在完全没调工具的情况下输出「已退款 / 已取消」的完整成功话术。
 * 写操作未开放时所有此类话术都必然是编造；开放写操作后也需以工具执行记录为准。
 * 词表保守：命中即标记，由 VerifyNode 降级并写入审计，不静默放过。
 */
public final class SuccessClaims {

    private static final List<String> SUCCESS_PATTERNS = List.of(
            "已退款", "退款成功", "退款已到账", "已为您退款", "成功退款",
            "已取消", "取消成功", "已为您取消", "已取消订单", "已关闭订单",
            "已下单", "下单成功", "已为您下单", "已提交订单",
            "已申请成功", "申请成功", "已为您提交申请",
            "退款处理中", "已为您处理");

    private SuccessClaims() {
    }

    public static boolean claimsSuccess(String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String text = answer.toLowerCase(Locale.ROOT);
        return SUCCESS_PATTERNS.stream().anyMatch(text::contains);
    }

    public static List<String> patterns() {
        return SUCCESS_PATTERNS;
    }
}
