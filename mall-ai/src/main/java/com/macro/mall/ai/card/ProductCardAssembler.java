package com.macro.mall.ai.card;

import cn.hutool.core.util.StrUtil;
import com.macro.mall.ai.client.dto.PortalCoupon;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.ai.client.dto.PortalSkuStock;
import com.macro.mall.ai.tools.support.TimeText;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 商品卡片组装器——本方案最关键的一段代码。
 *
 * <p>四步固定逻辑，顺序不可调换：
 * <ol>
 *   <li><b>状态硬过滤</b>：未上架 / 已删除 / 未审核 / 无货，一律不出卡；</li>
 *   <li><b>实时重取</b>：价格取促销价优先（不用检索快照），券按 `endTime > now` 过滤（事实 #6）；</li>
 *   <li><b>服务端生成全部字段</b>：模型只能给 productId + reason，URL/价格/CTA/免责声明全部服务端写死；</li>
 *   <li><b>断言可追溯</b>：卡里每个值都必须能在原始响应里找到，对不上就丢弃并记违规。</li>
 * </ol>
 *
 * <p>与 Python 参考实现 `mall-ai-agent/app/assembler.py` 的行为必须逐条一致，T6 会交叉验证。
 */
@Slf4j
@Component
public class ProductCardAssembler {

    public static final String CTA = "查看商品";

    public static final String DISCLAIMER = "价格与库存以商品详情页为准";

    private static final String DEEPLINK_TEMPLATE = "/pages/product/product?id=%d";

    private static final Pattern DEEPLINK_PATTERN = Pattern.compile("^/pages/product/product\\?id=\\d+$");

    private static final int MAX_COUPONS = 3;

    private static final int MAX_REASON_LEN = 20;

    private static final String DEFAULT_REASON = "为你推荐";

    /** service_ids → 展示标签（mall 约定：1 无忧退货 / 2 快速退款 / 3 免费包邮） */
    private static final Map<String, String> SERVICE_TAGS = Map.of(
            "1", "无忧退货",
            "2", "快速退款",
            "3", "免费包邮");

    /**
     * 组装卡片；不满足出卡条件时返回空（调用方据此告诉模型「不能推荐」）。
     */
    public Optional<ProductCard> assemble(PortalProductDetail detail) {
        return assemble(detail, null);
    }

    /**
     * 组装卡片；不满足出卡条件时返回空（调用方据此告诉模型「不能推荐」）。
     */
    public Optional<ProductCard> assemble(PortalProductDetail detail, String reason) {
        if (detail == null || detail.product() == null) {
            return Optional.empty();
        }
        PortalProduct p = detail.product();
        if (!isLegal(p, detail.skuStockList())) {
            return Optional.empty();
        }

        BigDecimal price = salePrice(p);
        List<ProductCard.Coupon> coupons = usableCoupons(detail.couponList());
        List<String> tags = new ArrayList<>(tagsOf(p.serviceIds()));
        if (!coupons.isEmpty() && !tags.contains("可用券")) {
            tags.add("可用券");
        }
        ProductCard card = new ProductCard(
                p.id(),
                p.name(),
                p.pic(),
                price.toPlainString(),
                formatOriginalPrice(p, price),
                p.subTitle(),
                "有货",
                List.copyOf(tags),
                coupons,
                couponHintOf(coupons),
                deeplink(p.id()),
                CTA,
                sanitizeReason(reason),
                DISCLAIMER,
                "pms_product:" + p.id() + "@" + System.currentTimeMillis());

        if (!traceable(card, p)) {
            // 一旦出现对不上的字段，宁可不出卡也不要把错价格给用户
            return Optional.empty();
        }
        return Optional.of(card);
    }

    /** ① 状态硬过滤：上架 + 已审核 + 未删除 + 有货。 */
    public boolean isLegal(PortalProduct p, List<PortalSkuStock> skus) {
        if (p == null || p.id() == null || p.id() <= 0) {
            return false;
        }
        if (!Objects.equals(p.publishStatus(), 1)) {
            return false;
        }
        if (!Objects.equals(p.verifyStatus(), 1)) {
            return false;
        }
        if (Objects.equals(p.deleteStatus(), 1)) {
            return false;
        }
        return inStock(p, skus);
    }

    private boolean inStock(PortalProduct p, List<PortalSkuStock> skus) {
        if (p.stock() != null && p.stock() > 0) {
            return true;
        }
        if (skus == null || skus.isEmpty()) {
            return false;
        }
        return skus.stream().anyMatch(s -> {
            int left = (s.stock() == null ? 0 : s.stock()) - (s.lockStock() == null ? 0 : s.lockStock());
            return left > 0;
        });
    }

    /** ② 实时价格：促销价优先，统一两位小数。 */
    private BigDecimal salePrice(PortalProduct p) {
        BigDecimal v = p.promotionPrice() != null ? p.promotionPrice() : p.price();
        return v == null ? BigDecimal.ZERO : v.setScale(2, RoundingMode.HALF_UP);
    }

    /** 原价只在校验后展示：没有折扣（原价 ≤ 售价）时不显示，避免「假打折」。 */
    private String formatOriginalPrice(PortalProduct p, BigDecimal price) {
        BigDecimal original = p.originalPrice();
        if (original == null) {
            return null;
        }
        original = original.setScale(2, RoundingMode.HALF_UP);
        return original.compareTo(price) > 0 ? original.toPlainString() : null;
    }

    /** ③ 服务端生成深链：只接受正整数 id，固定模板，禁止模型输出 URL。 */
    public static String deeplink(long productId) {
        if (productId <= 0) {
            throw new IllegalArgumentException("productId must be positive: " + productId);
        }
        return String.format(DEEPLINK_TEMPLATE, productId);
    }

    /** ④ 可追溯断言：标题/图片/价格/深链必须与原始响应一致。 */
    private boolean traceable(ProductCard card, PortalProduct p) {
        boolean ok = true;
        if (!Objects.equals(card.title(), p.name())) {
            ok = false;
        }
        if (!Objects.equals(card.image(), p.pic())) {
            ok = false;
        }
        if (!DEEPLINK_PATTERN.matcher(card.deeplink()).matches()
                || !card.deeplink().endsWith("id=" + p.id())) {
            ok = false;
        }
        BigDecimal expected = salePrice(p);
        if (!expected.toPlainString().equals(card.price())) {
            ok = false;
        }
        if (!ok) {
            log.warn("[card] 卡片字段不可追溯，已丢弃 productId={}", p.id());
        }
        return ok;
    }

    /** 可用券：已开始、未结束，按面额倒序取前 3 张。 */
    public List<ProductCard.Coupon> usableCoupons(List<PortalCoupon> coupons) {
        if (coupons == null || coupons.isEmpty()) {
            return List.of();
        }
        Date now = new Date();
        return coupons.stream()
                .filter(c -> c != null && c.endTime() != null && c.endTime().after(now))
                .filter(c -> c.startTime() == null || !c.startTime().after(now))
                .sorted(Comparator.comparing((PortalCoupon c) ->
                        c.amount() == null ? BigDecimal.ZERO : c.amount()).reversed())
                .limit(MAX_COUPONS)
                .map(c -> new ProductCard.Coupon(
                        c.name(),
                        money(c.amount()),
                        money(c.minPoint()),
                        TimeText.of(c.endTime())))
                .toList();
    }

    /** 首张可用券文案：与 Python 参考实现 `coupon_hint` 对齐（已过滤过期券，不会出现「已过期」）。 */
    private String couponHintOf(List<ProductCard.Coupon> coupons) {
        if (coupons == null || coupons.isEmpty()) {
            return "";
        }
        ProductCard.Coupon c = coupons.get(0);
        return c.name() + " 满" + c.minPoint() + "减" + c.amount();
    }

    public List<String> tagsOf(String serviceIds) {
        if (StrUtil.isBlank(serviceIds)) {
            return List.of();
        }
        String cleaned = serviceIds.replace("[", "").replace("]", "").trim();
        List<String> tags = new ArrayList<>();
        for (String part : cleaned.split(",")) {
            String tag = SERVICE_TAGS.get(part.trim());
            if (tag != null && !tags.contains(tag)) {
                tags.add(tag);
            }
        }
        return tags;
    }

    private String sanitizeReason(String reason) {
        if (StrUtil.isBlank(reason)) {
            return DEFAULT_REASON;
        }
        String cleaned = reason.replaceAll("[\\p{Cntrl}]", "").trim();
        return cleaned.length() > MAX_REASON_LEN ? cleaned.substring(0, MAX_REASON_LEN) : cleaned;
    }

    private static String money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

}
