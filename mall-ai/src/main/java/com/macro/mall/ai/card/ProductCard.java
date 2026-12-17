package com.macro.mall.ai.card;

import java.util.List;

/**
 * 商品卡片：**所有字段都由服务端生成**，模型只能提供 `productId` 与 `reason`。
 *
 * <p>为什么连 `deeplink` / `cta` / `disclaimer` 都写死在服务端：
 * 模型能输出的字符串，用户就能通过提示词影响——一旦允许模型产出 URL，就等于开放重定向；
 * 允许它写价格，就等于开放价格幻觉。卡片是「可信 UI」，不能有二创空间。
 *
 * @param price       已格式化为两位小数字符串（避免 299 / 299.00 两种形态）
 * @param stockHint   只给「有货 / 无货」，不暴露具体库存（防止被爬库存）
 * @param tags        服务保障标签，来自 {@code pms_product.service_ids}
 * @param source      可追溯来源：{@code pms_product:<id>@<epochMillis>}
 */
public record ProductCard(
        long productId,
        String title,
        String image,
        String price,
        String originalPrice,
        String subTitle,
        String stockHint,
        List<String> tags,
        List<Coupon> coupons,
        /** 首张可用券的一句话提示（无可用券为空串）；券已按有效期过滤 */
        String couponHint,
        String deeplink,
        String cta,
        String reason,
        String disclaimer,
        String source) {

    /** 卡片上展示的可用券（已按有效期过滤，按面额倒序）。 */
    public record Coupon(String name, String amount, String minPoint, String endTime) {
    }
}
