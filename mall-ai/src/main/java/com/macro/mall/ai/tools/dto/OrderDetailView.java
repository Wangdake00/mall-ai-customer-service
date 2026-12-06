package com.macro.mall.ai.tools.dto;

import java.math.BigDecimal;
import java.util.List;

/** 订单详情视图（收货人与手机号已脱敏，商品行只保留客服回答需要的信息）。 */
public record OrderDetailView(
        Long orderId,
        String orderSn,
        Integer status,
        String statusLabel,
        BigDecimal totalAmount,
        BigDecimal payAmount,
        String createTime,
        String paymentTime,
        String deliveryTime,
        String receiverName,
        String receiverPhone,
        String receiverAddress,
        String deliveryCompany,
        String deliverySn,
        List<Item> items) {

    public record Item(Long productId, String name, Integer quantity, BigDecimal price) {
    }
}
