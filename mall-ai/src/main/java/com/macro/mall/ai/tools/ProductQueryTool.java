package com.macro.mall.ai.tools;

import com.macro.mall.ai.client.PortalFeignClient;
import com.macro.mall.ai.client.dto.PortalCoupon;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.ai.client.dto.PortalSkuStock;
import com.macro.mall.ai.tools.dto.ProductCardView;
import com.macro.mall.ai.tools.dto.ProductSearchView;
import com.macro.mall.ai.tools.support.Guard;
import com.macro.mall.ai.tools.support.TimeText;
import com.macro.mall.ai.tools.support.ToolResult;
import com.macro.mall.common.api.CommonPage;
import com.macro.mall.common.api.CommonResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * 商品类只读工具（P1 两个）。匿名可用：与网关 `/mall-portal/product/**` 白名单一致。
 *
 * <p>两个必须做的后置过滤：
 * ① **下架/删除商品不进结果**——`/product/search` 会返回下架商品（事实 #4 的同类坑），
 *    直接透传会让客服推荐买不到的东西；
 * ② **过期券不进卡片**——本地样例券 `end_time` 是 2023-11-30（事实 #6），
 *    不过滤就是「价格幻觉」的一种。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductQueryTool {

    private static final int PAGE_SIZE = 5;
    private static final int MAX_COUPONS = 3;

    private final PortalFeignClient portal;

    @Tool(name = "searchProducts", description = """
            按关键词搜索在售商品，返回商品 id、名称、价格、库存等。用户想找某类商品（如「有没有耳机」）
            或问「有什么推荐」时调用。keyword 可为空（表示按默认排序浏览）。
            返回的价格是实时价格，不要用记忆里的价格回答。""")
    public ToolResult searchProducts(
            @ToolParam(description = "搜索关键词，例如 耳机、手机、连衣裙；可为空", required = false)
            String keyword,
            @ToolParam(description = "排序：0 相关度 / 1 新品 / 2 销量 / 3 价格升 / 4 价格降，缺省 0", required = false)
            Integer sort,
            @ToolParam(description = "页码，从 1 开始，缺省 1", required = false)
            Integer pageNum) {

        String kw = Guard.keyword(keyword);
        int st = Guard.productSort(sort);
        int pn = Guard.pageNum(pageNum);
        try {
            CommonResult<CommonPage<PortalProduct>> resp =
                    portal.searchProducts(kw, null, null, pn, PAGE_SIZE, st);
            if (resp == null) {
                return ToolResult.upstreamError();
            }
            if (resp.getCode() != 200) {
                log.warn("[tool:searchProducts] portal code={}, msg={}", resp.getCode(), resp.getMessage());
                return ToolResult.upstreamError();
            }
            CommonPage<PortalProduct> page = resp.getData();
            List<PortalProduct> raw = page == null || page.getList() == null ? List.of() : page.getList();
            List<ProductSearchView.Item> items = new ArrayList<>();
            for (PortalProduct p : raw) {
                if (!onSale(p)) {
                    continue;
                }
                items.add(new ProductSearchView.Item(p.id(), p.name(), price(p), money(p.originalPrice()),
                        p.subTitle(), p.stock(), p.sale()));
            }
            long total = page == null || page.getTotal() == null ? items.size() : page.getTotal();
            String msg = items.isEmpty()
                    ? (raw.isEmpty() ? "没有搜到相关商品" : "搜到的商品都已下架")
                    : "success";
            return new ToolResult(ToolResult.OK, msg, new ProductSearchView(total, pn, items));
        } catch (Exception e) {
            log.warn("[tool:searchProducts] portal call failed: {}", e.toString());
            return ToolResult.upstreamError();
        }
    }

    @Tool(name = "getProductCardData", description = """
            获取某个商品的卡片数据（实时价格、库存、可用优惠券）。用户明确提到某个商品、或你需要展示
            商品卡片时调用。返回的 coupon 已过滤过期券；商品下架或无货时会返回失败，不要硬推。""")
    public ToolResult getProductCardData(
            @ToolParam(description = "商品 id（来自 searchProducts 的返回）", required = true)
            Long productId) {

        if (!Guard.positiveId(productId)) {
            return ToolResult.invalidArg("productId 必须是正整数");
        }
        try {
            CommonResult<PortalProductDetail> resp = portal.productDetail(productId);
            if (resp == null) {
                return ToolResult.upstreamError();
            }
            if (resp.getCode() != 200 || resp.getData() == null || resp.getData().product() == null) {
                return ToolResult.notFound("没有找到这个商品。");
            }
            PortalProductDetail detail = resp.getData();
            PortalProduct p = detail.product();
            if (!onSale(p)) {
                return ToolResult.notFound("这个商品已下架，不能推荐给用户。");
            }
            if (!inStock(p, detail.skuStockList())) {
                return ToolResult.notFound("这个商品暂时无货，不能推荐给用户。");
            }

            List<ProductCardView.Coupon> coupons = usableCoupons(detail.couponList());
            ProductCardView card = new ProductCardView(p.id(), p.name(), price(p), money(p.originalPrice()),
                    p.subTitle(), p.pic(), p.stock(), p.sale(), coupons);
            return ToolResult.ok(card);
        } catch (Exception e) {
            log.warn("[tool:getProductCardData] portal call failed: {}", e.toString());
            return ToolResult.upstreamError();
        }
    }

    /** 在售：未删除且已上架。 */
    private boolean onSale(PortalProduct p) {
        if (p == null || p.id() == null) {
            return false;
        }
        boolean deleted = Objects.equals(p.deleteStatus(), 1);
        boolean unpublished = !Objects.equals(p.publishStatus(), 1);
        return !deleted && !unpublished;
    }

    /** 有货：SPU 库存 > 0，或任一 SKU 可用库存 > 0。 */
    private boolean inStock(PortalProduct p, List<PortalSkuStock> skus) {
        if (p.stock() != null && p.stock() > 0) {
            return true;
        }
        if (skus == null) {
            return false;
        }
        return skus.stream().anyMatch(s -> {
            int left = (s.stock() == null ? 0 : s.stock()) - (s.lockStock() == null ? 0 : s.lockStock());
            return left > 0;
        });
    }

    /** 可用券：已开始、未结束，按面额倒序取前 3 张。 */
    private List<ProductCardView.Coupon> usableCoupons(List<PortalCoupon> coupons) {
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
                .map(c -> new ProductCardView.Coupon(c.id(), c.name(), money(c.amount()),
                        money(c.minPoint()), TimeText.of(c.endTime())))
                .toList();
    }

    /** 售卖价：优先促销价，其次原售价。 */
    private static BigDecimal price(PortalProduct p) {
        BigDecimal v = p.promotionPrice() != null ? p.promotionPrice() : p.price();
        return money(v);
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

}
