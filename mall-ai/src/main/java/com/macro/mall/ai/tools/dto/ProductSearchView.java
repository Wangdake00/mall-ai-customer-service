package com.macro.mall.ai.tools.dto;

import java.math.BigDecimal;
import java.util.List;

/** 搜索结果视图。 */
public record ProductSearchView(long total, int pageNum, List<Item> products) {

    public record Item(
            Long productId,
            String name,
            BigDecimal price,
            BigDecimal originalPrice,
            String subTitle,
            Integer stock,
            Integer sale) {
    }
}
