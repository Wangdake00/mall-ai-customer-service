package com.macro.mall.ai.card;

import com.macro.mall.ai.client.dto.PortalCoupon;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.ai.client.dto.PortalSkuStock;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 卡片组装的确定性断言——这是「不会推下架商品 / 不会展示过期券 / 不会价格幻觉」的唯一保障。
 * 与 Python 参考实现 `app/assembler.py` 的行为必须逐条一致（T6 交叉验证）。
 */
class ProductCardAssemblerTest {

    private final ProductCardAssembler assembler = new ProductCardAssembler();

    private PortalProduct product(int publish, int verify, int deleted, int stock,
                                  String price, String promo, String original, String serviceIds) {
        return new PortalProduct(1L, "小米蓝牙耳机 Air2", "https://img.example.com/1.jpg", "SN1",
                new BigDecimal(price),
                promo == null ? null : new BigDecimal(promo),
                original == null ? null : new BigDecimal(original),
                "主动降噪", stock, 120, publish, deleted, verify, serviceIds, "小米", "数码");
    }

    private PortalProductDetail detail(PortalProduct p, List<PortalCoupon> coupons, List<PortalSkuStock> skus) {
        return new PortalProductDetail(p, coupons, skus);
    }

    @Test
    void legalProductProducesServerSourcedCard() {
        Optional<ProductCard> card = assembler.assemble(
                detail(product(1, 1, 0, 50, "199.00", "169.00", "249.00", "1,3"), List.of(), List.of()),
                "降噪且便宜");

        assertTrue(card.isPresent());
        ProductCard c = card.get();
        assertEquals(1L, c.productId());
        assertEquals("小米蓝牙耳机 Air2", c.title());
        assertEquals("169.00", c.price());                 // 促销价优先，两位小数
        assertEquals("249.00", c.originalPrice());
        assertEquals("有货", c.stockHint());
        assertEquals(List.of("无忧退货", "免费包邮"), c.tags());
        assertEquals("/pages/product/product?id=1", c.deeplink());
        assertEquals("查看商品", c.cta());
        assertEquals("降噪且便宜", c.reason());
        assertEquals("价格与库存以商品详情页为准", c.disclaimer());
        assertTrue(c.source().startsWith("pms_product:1@"));
    }

    @Test
    void unpublishedUnverifiedOrDeletedProductIsRejected() {
        List<PortalCoupon> none = List.of();
        assertFalse(assembler.assemble(detail(product(0, 1, 0, 50, "199.00", null, null, null), none, List.of())).isPresent(),
                "未上架不能出卡");
        assertFalse(assembler.assemble(detail(product(1, 0, 0, 50, "199.00", null, null, null), none, List.of())).isPresent(),
                "未审核不能出卡");
        assertFalse(assembler.assemble(detail(product(1, 1, 1, 50, "199.00", null, null, null), none, List.of())).isPresent(),
                "已删除不能出卡");
    }

    @Test
    void soldOutProductIsRejectedUnlessSkuHasStock() {
        PortalProduct soldOut = product(1, 1, 0, 0, "199.00", null, null, null);
        assertFalse(assembler.assemble(detail(soldOut, List.of(), List.of())).isPresent());

        PortalSkuStock sku = new PortalSkuStock(11L, "SKU1", "白色", null, null, 3, 1);
        assertTrue(assembler.assemble(detail(soldOut, List.of(), List.of(sku))).isPresent(),
                "SPU 库存为 0 但 SKU 有可用库存，应可出卡");
    }

    @Test
    void expiredCouponsAreFilteredAndSortedByAmount() {
        Date expired = new Date(System.currentTimeMillis() - 86_400_000L);
        Date future = new Date(System.currentTimeMillis() + 86_400_000L);
        List<PortalCoupon> coupons = List.of(
                new PortalCoupon(1L, "过期券", new BigDecimal("50.00"), new BigDecimal("100.00"), null, expired, 0, null),
                new PortalCoupon(2L, "小券", new BigDecimal("5.00"), new BigDecimal("50.00"), null, future, 0, null),
                new PortalCoupon(3L, "大券", new BigDecimal("20.00"), new BigDecimal("150.00"), null, future, 0, null));

        ProductCard card = assembler.assemble(
                detail(product(1, 1, 0, 50, "199.00", null, null, null), coupons, List.of()), null).orElseThrow();

        assertEquals(2, card.coupons().size());
        assertEquals("大券", card.coupons().get(0).name());   // 面额倒序
        assertEquals("小券", card.coupons().get(1).name());
        assertTrue(card.coupons().stream().noneMatch(c -> c.name().equals("过期券")));
    }

    @Test
    void originalPriceIsHiddenWhenNotADiscount() {
        ProductCard noDiscount = assembler.assemble(
                detail(product(1, 1, 0, 50, "199.00", null, "199.00", null), List.of(), List.of()), null).orElseThrow();
        assertNull(noDiscount.originalPrice(), "原价 ≤ 售价时不能显示划线价，避免假打折");

        ProductCard noOriginal = assembler.assemble(
                detail(product(1, 1, 0, 50, "199.00", null, null, null), List.of(), List.of()), null).orElseThrow();
        assertNull(noOriginal.originalPrice());
    }

    @Test
    void priceIsAlwaysTwoDecimals() {
        ProductCard card = assembler.assemble(
                detail(product(1, 1, 0, 50, "299", null, null, null), List.of(), List.of()), null).orElseThrow();
        assertEquals("299.00", card.price());
    }

    @Test
    void reasonIsSanitizedAndTruncated() {
        String longReason = "这是一个非常非常长的推荐理由用来测试截断行为是否生效并且超过二十个字";
        ProductCard card = assembler.assemble(
                detail(product(1, 1, 0, 50, "199.00", null, null, null), List.of(), List.of()),
                longReason).orElseThrow();
        assertEquals(20, card.reason().length());

        ProductCard blank = assembler.assemble(
                detail(product(1, 1, 0, 50, "199.00", null, null, null), List.of(), List.of()),
                "   ").orElseThrow();
        assertEquals("为你推荐", blank.reason());
    }

    @Test
    void deeplinkRejectsNonPositiveId() {
        assertThrows(IllegalArgumentException.class, () -> ProductCardAssembler.deeplink(0));
        assertThrows(IllegalArgumentException.class, () -> ProductCardAssembler.deeplink(-3));
        assertEquals("/pages/product/product?id=42", ProductCardAssembler.deeplink(42));
    }

    @Test
    void unknownServiceIdsAreIgnored() {
        assertEquals(List.of(), assembler.tagsOf("8,9"));
        assertEquals(List.of("快速退款"), assembler.tagsOf("[2]"));
        assertEquals(List.of("无忧退货", "快速退款", "免费包邮"), assembler.tagsOf("1,2,3"));
    }

}
