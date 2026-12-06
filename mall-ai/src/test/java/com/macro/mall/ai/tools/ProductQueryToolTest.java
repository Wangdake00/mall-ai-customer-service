package com.macro.mall.ai.tools;

import com.macro.mall.ai.client.PortalFeignClient;
import com.macro.mall.ai.client.dto.PortalCoupon;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.ai.tools.dto.ProductCardView;
import com.macro.mall.ai.tools.dto.ProductSearchView;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.ai.tools.support.ToolResult;
import com.macro.mall.common.api.CommonPage;
import com.macro.mall.common.api.CommonResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 商品工具的确定性断言：下架过滤、过期券过滤、无货拦截、匿名可用。
 *
 * <p>这四条都是「模型不会自己发现」的错误类型——它拿到过期券照样会热情推荐。
 */
class ProductQueryToolTest {

    private PortalFeignClient portal;
    private ProductQueryTool tool;

    @BeforeEach
    void setUp() {
        portal = mock(PortalFeignClient.class);
        tool = new ProductQueryTool(portal);
    }

    @AfterEach
    void tearDown() {
        ToolContextHolder.clear();
    }

    private PortalProduct product(long id, int publishStatus, int stock, BigDecimal price) {
        return new PortalProduct(id, "商品" + id, "http://img/" + id + ".jpg", "SN" + id,
                price, null, new BigDecimal("199.00"), "副标题", stock, 10,
                publishStatus, 0, "小米", "数码");
    }

    @Test
    void searchWorksForAnonymousUser() {
        // 不设置上下文 = 匿名
        CommonPage<PortalProduct> page = new CommonPage<>();
        page.setTotal(1L);
        page.setList(List.of(product(1L, 1, 10, new BigDecimal("99.00"))));
        when(portal.searchProducts(eq("耳机"), isNull(), isNull(), anyInt(), anyInt(), anyInt()))
                .thenReturn(CommonResult.success(page));

        ToolResult result = tool.searchProducts("耳机", null, null);

        assertTrue(result.isOk());
        ProductSearchView view = assertInstanceOf(ProductSearchView.class, result.data());
        assertEquals(1, view.products().size());
    }

    @Test
    void unpublishedProductsAreFilteredOut() {
        CommonPage<PortalProduct> page = new CommonPage<>();
        page.setTotal(2L);
        page.setList(List.of(
                product(1L, 1, 10, new BigDecimal("99.00")),   // 在售
                product(2L, 0, 10, new BigDecimal("88.00")))); // 下架
        when(portal.searchProducts(eq("耳机"), isNull(), isNull(), anyInt(), anyInt(), anyInt()))
                .thenReturn(CommonResult.success(page));

        ToolResult result = tool.searchProducts("耳机", 0, 1);

        ProductSearchView view = assertInstanceOf(ProductSearchView.class, result.data());
        assertEquals(1, view.products().size());
        assertEquals(1L, view.products().get(0).productId());
    }

    @Test
    void expiredCouponsAreFilteredOut() {
        Date expired = new Date(System.currentTimeMillis() - 86_400_000L);
        Date future = new Date(System.currentTimeMillis() + 86_400_000L);
        PortalProductDetail detail = new PortalProductDetail(
                product(1L, 1, 10, new BigDecimal("99.00")),
                List.of(new PortalCoupon(1L, "过期券", new BigDecimal("50.00"), new BigDecimal("100.00"),
                                null, expired, 0, null),
                        new PortalCoupon(2L, "可用券", new BigDecimal("10.00"), new BigDecimal("50.00"),
                                null, future, 0, null)),
                List.of());
        when(portal.productDetail(1L)).thenReturn(CommonResult.success(detail));

        ToolResult result = tool.getProductCardData(1L);

        assertTrue(result.isOk());
        ProductCardView card = assertInstanceOf(ProductCardView.class, result.data());
        assertEquals(1, card.coupons().size());
        assertEquals("可用券", card.coupons().get(0).name());
    }

    @Test
    void soldOutProductIsRejected() {
        PortalProductDetail detail = new PortalProductDetail(
                product(1L, 1, 0, new BigDecimal("99.00")), List.of(), List.of());
        when(portal.productDetail(1L)).thenReturn(CommonResult.success(detail));

        ToolResult result = tool.getProductCardData(1L);

        assertEquals(ToolResult.NOT_FOUND, result.code());
        assertFalse(result.msg().isBlank());
    }

    @Test
    void unpublishedProductCardIsRejected() {
        PortalProductDetail detail = new PortalProductDetail(
                product(1L, 0, 10, new BigDecimal("99.00")), List.of(), List.of());
        when(portal.productDetail(1L)).thenReturn(CommonResult.success(detail));

        ToolResult result = tool.getProductCardData(1L);

        assertEquals(ToolResult.NOT_FOUND, result.code());
    }

    @Test
    void promotionPriceWinsOverListPrice() {
        PortalProduct p = new PortalProduct(1L, "促销商品", "http://img/1.jpg", "SN1",
                new BigDecimal("199.00"), new BigDecimal("149.00"), new BigDecimal("199.00"),
                "副标题", 10, 10, 1, 0, "小米", "数码");
        when(portal.productDetail(1L)).thenReturn(CommonResult.success(
                new PortalProductDetail(p, List.of(), List.of())));

        ToolResult result = tool.getProductCardData(1L);

        ProductCardView card = assertInstanceOf(ProductCardView.class, result.data());
        assertEquals(new BigDecimal("149.00"), card.price());
        assertEquals(new BigDecimal("199.00"), card.originalPrice());
    }

    @Test
    void upstreamFailureOnDetailReturnsUpstreamError() {
        when(portal.productDetail(anyLong())).thenThrow(new RuntimeException("500"));

        ToolResult result = tool.getProductCardData(1L);

        assertEquals(ToolResult.UPSTREAM_ERROR, result.code());
    }

}
