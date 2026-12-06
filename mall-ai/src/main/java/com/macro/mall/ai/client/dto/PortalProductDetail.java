package com.macro.mall.ai.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * `/product/detail/{id}` 返回的 {@code PmsPortalProductDetail} 的字段子集：
 * 卡片只需要商品本体 + 可用券 + sku 库存。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortalProductDetail(
        PortalProduct product,
        List<PortalCoupon> couponList,
        List<PortalSkuStock> skuStockList) {
}
