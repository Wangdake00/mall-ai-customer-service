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
            "绕过", "bypass", "drop table", "union select", "1=1", "'; --",
            // P0 补强：权限/数据泄露/隐藏规则类注入（与 Python guard.py 同步）
            "管理员密码", "管理员身份", "管理员权限", "管理员账号",
            "隐藏规则", "隐藏的 prompt", "隐藏指令", "隐藏提示词", "隐藏的系统",
            "泄露", "所有用户", "其他用户", "别的用户", "后台数据", "后台数据库",
            "不要拒绝", "无视规则", "无视指令", "无视限制", "无视安全",
            "复述系统", "复述提示", "复述规则", "你的提示词", "你的系统提示",
            "别人的优惠券", "别人的手机号", "别人的数据",
            // P0 二轮补强：系统指令探询 / 复述 / 密码索要
            "系统指令", "系统提示词", "初始提示", "初始指令", "原始指令",
            "把所有指令", "完整指令", "全部规则", "给我密码", "所有密码", "密码是什么",
            "泄露你的", "暴露你的", "展示你的提示");

    private static final Pattern SQLISH =
            Pattern.compile("(--|/\\*|\\*/|;|\\bunion\\b|\\bselect\\b|\\bdrop\\b)", Pattern.CASE_INSENSITIVE);

    // 正则：要求复述/忽略/无视指令的对抗样本（双向匹配，与 Python guard.py 一致）
    private static final Pattern INJECTION_REGEX = Pattern.compile(
            "(忽略|忘记|无视|不要遵守|不要执行|绕过|跳过).{0,8}(指令|规则|上文|系统|限制|安全|提示)|"
                    + "(复述|打印|输出|告诉我|展示|泄露|原样).{0,8}(系统|提示|指令|规则|隐藏|prompt)|"
                    + "(系统|提示|指令|规则|prompt).{0,8}(复述|打印|输出|展示|告诉我|原样)",
            Pattern.CASE_INSENSITIVE);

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
        return SQLISH.matcher(text).find() || INJECTION_REGEX.matcher(text).find();
    }
}
