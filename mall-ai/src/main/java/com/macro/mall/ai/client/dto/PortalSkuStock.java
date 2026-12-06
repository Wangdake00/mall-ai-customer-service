package com.macro.mall.ai.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * SKU 库存（只取判断「有没有货」需要的字段）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortalSkuStock(
        Long id,
        String skuCode,
        String sp1,
        String sp2,
        String sp3,
        Integer stock,
        Integer lockStock) {
}
