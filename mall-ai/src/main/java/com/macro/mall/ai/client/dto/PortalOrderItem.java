package com.macro.mall.ai.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;

/**
 * 订单内商品行（只保留客服回答需要的字段）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortalOrderItem(
        Long productId,
        String productName,
        Integer productQuantity,
        BigDecimal productPrice,
        BigDecimal realAmount,
        String productAttr) {
}
