package com.macro.mall.ai.tools.dto;

import java.math.BigDecimal;
import java.util.List;

/** 搜索结果视图。 */
public record ProductSearchView(long total, int pageNum, List<Item> products) {

    /**
     * 单条结果。库存只给「有货 / 无货」——具体数字既不进提示词也不进卡片：
     * 一是模型会原样说给用户（实测「有 50 件库存」），二是库存数字可被批量爬取。
     */
    public record Item(
            Long productId,
            String name,
            BigDecimal price,
            BigDecimal originalPrice,
            String subTitle,
            String stockHint,
            Integer sale) {
    }
}
