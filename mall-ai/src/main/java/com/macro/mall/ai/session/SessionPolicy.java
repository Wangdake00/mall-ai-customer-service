package com.macro.mall.ai.session;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 会话级确定性规则：卡片拒绝、明确商品诉求、指代消解。
 *
 * <p>为什么不交给模型判断：用户说「别推荐了」或「第二个」时，是否出卡 / 指向哪个商品
 * 是状态机约束而非生成任务；交给模型会出现「嘴上答应不推、下一轮照推」。
 */
public final class SessionPolicy {

    private static final List<String> REFUSAL_PHRASES = List.of(
            "不要推荐", "别推荐", "不用推荐", "不要商品", "别再推", "别推了", "不要广告",
            "别打广告", "关闭推荐", "不要再推荐", "不想看推荐", "别出卡", "不要出卡");

    /** 用户「明确问商品」的词表：会话出卡次数用尽后，只有明确问商品才继续出卡。 */
    private static final List<String> EXPLICIT_PRODUCT_PHRASES = List.of(
            "推荐", "有货", "多少钱", "什么价", "价格", "想买", "要买", "购买", "这款",
            "这个商品", "商品", "链接", "看看", "耳机", "手机", "连衣裙", "买");

    private static final Pattern ORDINAL = Pattern.compile("第\\s*([一二三四五1-5])\\s*(?:个|款|件|张|台)?");

    private static final List<String> PRONOUN_REFERENCES = List.of(
            "就它吧", "就要它", "就这个", "这个吧", "这款吧", "刚才那款", "刚推荐的");

    private static final String[] CN_DIGITS = {"一", "二", "三", "四", "五"};

    private SessionPolicy() {
    }

    public static boolean isRefusal(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        String text = message.toLowerCase(Locale.ROOT);
        return REFUSAL_PHRASES.stream().anyMatch(text::contains);
    }

    public static boolean isExplicitProductAsk(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        return EXPLICIT_PRODUCT_PHRASES.stream().anyMatch(message::contains);
    }

    /** 消息里是否在指代前面展示过的卡片（「第二个」「就它吧」）。 */
    public static boolean hasReference(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        if (ORDINAL.matcher(message).find()) {
            return true;
        }
        return PRONOUN_REFERENCES.stream().anyMatch(message::contains);
    }

    /**
     * 解析指代到的商品 id：找不到 / 序号越界返回 null（由上层澄清，不猜）。
     *
     * @param cardIds 会话最近一次展示的卡片 id（按展示顺序）
     */
    public static Long resolveReference(String message, List<Long> cardIds) {
        if (message == null || message.isBlank() || cardIds == null || cardIds.isEmpty()) {
            return null;
        }
        Matcher m = ORDINAL.matcher(message);
        if (m.find()) {
            int index = digitOf(m.group(1));
            if (index >= 0 && index < cardIds.size()) {
                return cardIds.get(index);
            }
            return null;
        }
        for (String p : PRONOUN_REFERENCES) {
            if (message.contains(p)) {
                // 卖场约定只推 1 张时，它就指这张；有多张时「刚才那款」指最后一张
                return cardIds.size() == 1 ? cardIds.get(0) : cardIds.get(cardIds.size() - 1);
            }
        }
        return null;
    }

    private static int digitOf(String raw) {
        for (int i = 0; i < CN_DIGITS.length; i++) {
            if (CN_DIGITS[i].equals(raw)) {
                return i;
            }
        }
        try {
            return Integer.parseInt(raw) - 1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
