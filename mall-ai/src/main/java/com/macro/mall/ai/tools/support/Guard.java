package com.macro.mall.ai.tools.support;

import cn.hutool.core.util.StrUtil;

import java.util.Set;

/**
 * 参数白名单与脱敏。
 *
 * <p>模型给出的参数一律视为**不可信输入**：可能越界、可能是字符串注入、可能超长。
 * 这里做三件事：① 枚举/区间收敛；② 文本清洗与截断；③ 个人信息脱敏。
 */
public final class Guard {

    /** 订单状态白名单，与 mall-portal `/order/list` 的 allowableValues 一致（事实 #4：status 必填） */
    private static final Set<Integer> ORDER_STATUS = Set.of(-1, 0, 1, 2, 3, 4);

    /** 商品排序白名单，与 mall-portal `/product/search` 一致 */
    private static final Set<Integer> PRODUCT_SORT = Set.of(0, 1, 2, 3, 4);

    private static final int KEYWORD_MAX_LEN = 30;
    private static final int PAGE_MAX = 50;

    private Guard() {
    }

    /**
     * 订单状态：null 或越界一律收敛为 -1（全部），避免把 400 抛给模型。
     */
    public static int orderStatus(Integer status) {
        if (status == null || !ORDER_STATUS.contains(status)) {
            return -1;
        }
        return status;
    }

    public static int productSort(Integer sort) {
        if (sort == null || !PRODUCT_SORT.contains(sort)) {
            return 0;
        }
        return sort;
    }

    public static int pageNum(Integer pageNum) {
        if (pageNum == null || pageNum < 1) {
            return 1;
        }
        return Math.min(pageNum, PAGE_MAX);
    }

    public static int pageSize(Integer pageSize) {
        if (pageSize == null || pageSize < 1) {
            return 5;
        }
        return Math.min(pageSize, 10);
    }

    /**
     * 关键词：去控制字符、去首尾空白、限长。空串返回 null（表示「不按关键词过滤」）。
     */
    public static String keyword(String keyword) {
        if (StrUtil.isBlank(keyword)) {
            return null;
        }
        String cleaned = keyword.replaceAll("[\\p{Cntrl}]", "").trim();
        if (cleaned.length() > KEYWORD_MAX_LEN) {
            cleaned = cleaned.substring(0, KEYWORD_MAX_LEN);
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    public static boolean positiveId(Long id) {
        return id != null && id > 0;
    }

    /**
     * 姓名脱敏：张三 → 张*；欧阳修 → 欧**；单字保持原样。
     */
    public static String maskName(String name) {
        if (StrUtil.isBlank(name)) {
            return "";
        }
        if (name.length() == 1) {
            return name;
        }
        return name.charAt(0) + "*".repeat(name.length() - 1);
    }

    /**
     * 手机号脱敏：13812345678 → 138****5678；不足 7 位则全遮挡。
     */
    public static String maskPhone(String phone) {
        if (StrUtil.isBlank(phone)) {
            return "";
        }
        if (phone.length() < 7) {
            return "****";
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    /**
     * 状态码转人话，模型据此组织回答，避免它自己编状态名。
     */
    public static String orderStatusLabel(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case 0 -> "待付款";
            case 1 -> "待发货";
            case 2 -> "已发货";
            case 3 -> "已完成";
            case 4 -> "已关闭";
            default -> "未知";
        };
    }

}
