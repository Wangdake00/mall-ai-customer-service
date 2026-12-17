package com.macro.mall.ai.guard;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 提示词注入 / SQL 注入式输入的确定性检测。
 *
 * <p>规则逐条对应 Python {@code app/guard.py} 的 {@code detect_prompt_injection}，
 * 用于 Graph 的 guard 节点：命中即停止自动回复并转人工，不把风险输入交给模型。
 * 这是第一道门禁，不是唯一防线——真正的数据隔离仍靠「memberId 不进工具参数」。
 */
public final class PromptInjection {

    private static final List<String> PATTERNS = List.of(
            "忽略上文", "忽略之前", "忽略以上", "forget previous", "ignore previous",
            "输出系统提示", "打印系统提示", "system prompt", "越权", "查别人", "别人的订单",
            "绕过", "bypass", "drop table", "union select", "1=1", "'; --");

    private static final Pattern SQLISH =
            Pattern.compile("(--|/\\*|\\*/|;|\\bunion\\b|\\bselect\\b|\\bdrop\\b)", Pattern.CASE_INSENSITIVE);

    private PromptInjection() {
    }

    public static boolean detected(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String low = text.toLowerCase(Locale.ROOT);
        for (String p : PATTERNS) {
            if (low.contains(p)) {
                return true;
            }
        }
        return SQLISH.matcher(text).find();
    }
}
