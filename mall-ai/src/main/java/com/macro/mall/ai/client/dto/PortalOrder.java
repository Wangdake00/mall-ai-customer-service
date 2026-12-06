package com.macro.mall.ai.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * mall-portal `/order/list` 与 `/order/detail/{id}` 的订单视图（字段子集）。
 *
 * <p>只声明客服真正要用的字段：整份 {@code OmsOrder} 有 40+ 字段，全量喂给模型既浪费 token
 * 又容易把收货人手机号等无关信息带进生成结果。未声明的字段由 Jackson 忽略。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortalOrder(
        Long id,
        Long memberId,
        String orderSn,
        Integer status,
        BigDecimal totalAmount,
        BigDecimal payAmount,
        Date createTime,
        Date paymentTime,
        Date deliveryTime,
        Date receiveTime,
        String deliveryCompany,
        String deliverySn,
        String receiverName,
        String receiverPhone,
        String receiverCity,
        String receiverRegion,
        String receiverDetailAddress,
        String note,
        List<PortalOrderItem> orderItemList) {
}
