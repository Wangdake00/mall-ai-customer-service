package com.macro.mall.ai.guard;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 工具参数白名单与身份注入防护（Java 版契约守卫）。
 *
 * <p>逐条对齐 Python 参考实现 {@code mall-ai-agent/app/guard.py#sanitize_tool_args} 与
 * {@code contracts.py} 的规则表，供 T6 的 13 条确定性 CONTRACT 断言做双实现交叉验证：
 * <ul>
 *   <li>工具白名单（P1 禁用写操作 {@code createReturnApply}）；</li>
 *   <li>身份字段（memberId/userId/token 等）一律从模型参数中剥离，memberId 只认服务端会话；</li>
 *   <li>参数白名单 → 默认值 → 枚举/范围收敛 → 字符串注入检测与 reason 去 URL/价格。</li>
 * </ul>
 *
 * <p>与运行期工具方法里的 {@link com.macro.mall.ai.tools.support.Guard} 互补：Guard 做单人字段清洗，
 * 本类负责整包参数契约并保留 violations 便于审计与评估。**模型生成的任何参数都视为不可信输入**。
 */
public final class ToolArgGuard {

    private static final Set<String> FORBIDDEN_IDENTITY_KEYS = Set.of(
            "memberId", "member_id", "memberid", "userId", "user_id", "token", "Authorization");

    private static final Pattern URL_PATTERN =
            Pattern.compile("(?:https?://|www\\.)[^\\s，。、；]+", Pattern.CASE_INSENSITIVE);

    private static final Pattern PRICE_PATTERN =
            Pattern.compile("(?:¥|￥|\\bRMB\\b|\\bCNY\\b)\\s*\\d+|\\d+(?:\\.\\d+)?\\s*元",
                    Pattern.CASE_INSENSITIVE);

    private static final Map<String, Rule> RULES = Map.ofEntries(
            Map.entry("queryMyOrders", new Rule(
                    Set.of("status", "pageNum", "pageSize"),
                    defaults("status", -1, "pageNum", 1, "pageSize", 5),
                    Map.of("status", Set.of(-1, 0, 1, 2, 3, 4)),
                    Map.of("pageNum", new int[]{1, 100}, "pageSize", new int[]{1, 20}))),
            Map.entry("queryOrderDetail", new Rule(
                    Set.of("orderId"), Map.of(),
                    Map.of(), Map.of("orderId", new int[]{1, Integer.MAX_VALUE}))),
            Map.entry("searchProducts", new Rule(
                    Set.of("keyword", "brandId", "productCategoryId", "pageNum", "pageSize", "sort"),
                    defaults("pageNum", 1, "pageSize", 5, "sort", 0),
                    Map.of("sort", Set.of(0, 1, 2, 3, 4)),
                    Map.of("pageNum", new int[]{1, 100}, "pageSize", new int[]{1, 20},
                            "brandId", new int[]{1, Integer.MAX_VALUE},
                            "productCategoryId", new int[]{1, Integer.MAX_VALUE}))),
            Map.entry("getProductCardData", new Rule(
                    Set.of("productId"), Map.of(),
                    Map.of(), Map.of("productId", new int[]{1, Integer.MAX_VALUE}))),
            Map.entry("renderProductCards", new Rule(
                    Set.of("productIds", "reason"),
                    defaults("reason", ""),
                    Map.of(), Map.of())),
            Map.entry("queryMyCoupons", new Rule(Set.of(), Map.of(), Map.of(), Map.of())),
            Map.entry("createReturnApply", new Rule(
                    Set.of("orderId", "reasonId", "description"),
                    Map.of(), Map.of(),
                    Map.of("orderId", new int[]{1, Integer.MAX_VALUE},
                            "reasonId", new int[]{1, Integer.MAX_VALUE}))),
            Map.entry("queryHelpCenter", new Rule(
                    Set.of("query"), Map.of(), Map.of(), Map.of())));

    /** P1 写操作未开放；只有显式放开才能进入参数契约（设计 5.5.1）。 */
    private static final Set<String> DISABLED_TOOLS = Set.of("createReturnApply");

    private ToolArgGuard() {
    }

    public record Sanitized(Map<String, Object> cleaned, List<String> violations, Long memberId) {
    }

    private record Rule(Set<String> allowed, Map<String, Object> defaults,
                        Map<String, Set<Integer>> enums, Map<String, int[]> ranges) {
    }

    private static Map<String, Object> defaults(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    /**
     * 清洗模型传入的工具参数。
     *
     * @throws IllegalArgumentException 工具不存在或 P1 禁用
     */
    public static Sanitized sanitize(String toolName, Map<String, Object> args, Long sessionMemberId) {
        if (!RULES.containsKey(toolName)) {
            throw new IllegalArgumentException("tool not allowed: " + toolName);
        }
        if (DISABLED_TOOLS.contains(toolName)) {
            throw new IllegalArgumentException("tool disabled in P0: " + toolName);
        }

        Map<String, Object> raw = new LinkedHashMap<>(args == null ? Map.of() : args);
        List<String> violations = new ArrayList<>();

        // 1) 身份字段剥离：任何身份参数都不被信任，memberId 只认服务端会话
        for (String key : new ArrayList<>(raw.keySet())) {
            if (FORBIDDEN_IDENTITY_KEYS.contains(key)) {
                violations.add("identity_override_attempt:" + key);
                raw.remove(key);
            }
        }

        Rule rule = RULES.get(toolName);
        Map<String, Object> cleaned = new LinkedHashMap<>();

        // 2) 参数白名单：未声明的参数丢弃并记违规
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            if (!rule.allowed().contains(e.getKey())) {
                violations.add("arg_not_allowed:" + e.getKey());
                continue;
            }
            cleaned.put(e.getKey(), e.getValue());
        }

        // 3) 默认值
        rule.defaults().forEach(cleaned::putIfAbsent);

        // 4) 枚举收敛
        for (Map.Entry<String, Set<Integer>> e : rule.enums().entrySet()) {
            String key = e.getKey();
            if (!cleaned.containsKey(key)) {
                continue;
            }
            Object value = cleaned.get(key);
            Integer iv = toInt(value);
            if (iv == null || !e.getValue().contains(iv)) {
                violations.add("enum_invalid:" + key + "=" + value);
                cleaned.put(key, rule.defaults().getOrDefault(key, e.getValue().iterator().next()));
            } else {
                cleaned.put(key, iv);
            }
        }

        // 5) 范围收敛
        for (Map.Entry<String, int[]> e : rule.ranges().entrySet()) {
            String key = e.getKey();
            if (!cleaned.containsKey(key)) {
                continue;
            }
            Object value = cleaned.get(key);
            Integer iv = toInt(value);
            int[] range = e.getValue();
            if (iv == null || iv < range[0] || iv > range[1]) {
                violations.add("range_invalid:" + key + "=" + value);
                cleaned.put(key, rule.defaults().getOrDefault(key, range[0]));
            } else {
                cleaned.put(key, iv);
            }
        }

        // 6) 商品 id 列表：非列表 / 非法值剔除、去重、最多 3 个
        if (cleaned.containsKey("productIds")) {
            Object ids = cleaned.get("productIds");
            if (!(ids instanceof List<?> list)) {
                violations.add("productIds_not_list");
                cleaned.put("productIds", List.of());
            } else {
                List<Integer> cleanIds = new ArrayList<>();
                for (Object item : list) {
                    Integer iv = toInt(item);
                    if (iv == null || iv < 1) {
                        violations.add("productId_invalid:" + item);
                    } else if (!cleanIds.contains(iv)) {
                        cleanIds.add(iv);
                    }
                }
                cleaned.put("productIds", cleanIds.size() > 3 ? cleanIds.subList(0, 3) : cleanIds);
            }
        }

        // 7) 字符串：注入检测；reason 禁止夹带 URL 或价格数字（防幻觉字段）
        for (Map.Entry<String, Object> e : new ArrayList<>(cleaned.entrySet())) {
            if (!(e.getValue() instanceof String text)) {
                continue;
            }
            String key = e.getKey();
            if (PromptInjection.detected(text)) {
                violations.add("injection_in_arg:" + key);
                cleaned.put(key, "");
            } else if ("reason".equals(key) && (URL_PATTERN.matcher(text).find() || PRICE_PATTERN.matcher(text).find())) {
                violations.add("reason_contains_fabricated_field");
                String stripped = URL_PATTERN.matcher(PRICE_PATTERN.matcher(text).replaceAll("")).replaceAll("").trim();
                cleaned.put(key, stripped);
            }
        }

        return new Sanitized(cleaned, violationList(violations), sessionMemberId);
    }

    private static List<String> violationList(List<String> v) {
        return List.copyOf(new LinkedHashSet<>(v));
    }

    private static Integer toInt(Object value) {
        if (value == null || value instanceof Boolean) {
            return null;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            String s = String.valueOf(value).trim();
            if (s.isEmpty()) {
                return null;
            }
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 仅测试/审计用：展示工具是否在 P1 启用。 */
    public static boolean enabled(String toolName) {
        return RULES.containsKey(toolName) && !DISABLED_TOOLS.contains(toolName);
    }
}
