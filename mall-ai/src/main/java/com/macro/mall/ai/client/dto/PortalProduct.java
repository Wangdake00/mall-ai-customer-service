package com.macro.mall.ai.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;

/**
 * 商品视图（`/product/search` 返回 {@code PmsProduct}，`/product/detail/{id}` 里也含一份）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortalProduct(
        Long id,
        String name,
        String pic,
        String productSn,
        BigDecimal price,
        BigDecimal promotionPrice,
        BigDecimal originalPrice,
        String subTitle,
        Integer stock,
        Integer sale,
        Integer publishStatus,
        Integer deleteStatus,
        Integer verifyStatus,
        String serviceIds,
        String brandName,
        String productCategoryName) {
}
