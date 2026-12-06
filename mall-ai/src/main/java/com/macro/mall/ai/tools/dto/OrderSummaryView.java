package com.macro.mall.ai.tools.dto;

import java.math.BigDecimal;

/** 订单列表里的一行（给模型 / 前端的最小必要字段）。 */
public record OrderSummaryView(
        Long orderId,
        String orderSn,
        Integer status,
        String statusLabel,
        BigDecimal totalAmount,
        String createTime) {
}
