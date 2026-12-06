package com.macro.mall.ai.tools.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 商品卡片数据（T4 的 ProductCardAssembler 会基于它组装前端卡片）。
 *
 * <p>字段都来自实时详情接口：价格不能缓存、券必须过滤过期（事实 #6）。
 */
public record ProductCardView(
        Long productId,
        String name,
        BigDecimal price,
        BigDecimal originalPrice,
        String subTitle,
        String pic,
        Integer stock,
        Integer sale,
        List<Coupon> coupons) {

    /** 只保留展示需要的券字段，且已在工具内按有效期过滤。 */
    public record Coupon(Long id, String name, BigDecimal amount, BigDecimal minPoint, String endTime) {
    }
}
