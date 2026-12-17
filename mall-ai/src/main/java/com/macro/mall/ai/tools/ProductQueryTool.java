package com.macro.mall.ai.tools;

import com.macro.mall.ai.audit.ToolCallCollector;
import com.macro.mall.ai.card.CardCollector;
import com.macro.mall.ai.card.ProductCard;
import com.macro.mall.ai.card.ProductCardAssembler;
import com.macro.mall.ai.client.PortalFeignClient;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.ai.tools.dto.ProductSearchView;
import com.macro.mall.ai.tools.support.Guard;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.ai.tools.support.ToolResult;
import com.macro.mall.common.api.CommonPage;
import com.macro.mall.common.api.CommonResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 商品类只读工具（P1 两个）。匿名可用：与网关 `/mall-portal/product/**` 白名单一致。
 *
 * <p>两个必须做的后置过滤：
 * ① **下架/未审核/已删除商品不进结果**——`/product/search` 会返回下架商品，
 *    直接透传会让客服推荐买不到的东西；
 * ② **卡片走 {@link ProductCardAssembler}**——价格实时、过期券过滤、深链与字段全部服务端生成。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductQueryTool {

    private static final int PAGE_SIZE = 5;

    private final PortalFeignClient portal;

    private final ProductCardAssembler cardAssembler;

    @Tool(name = "searchProducts", description = """
            按关键词搜索在售商品，返回商品 id、名称、价格、库存等。用户想找某类商品（如「有没有耳机」）
            或问「有什么推荐」时调用。keyword 可为空（表示按默认排序浏览）。
            返回的价格是实时价格，不要用记忆里的价格回答。
            系统会自动为**第一条结果**生成商品卡片，回答时优先介绍第一条；若要推荐其他商品，
            再调用 getProductCardData。""")
    public ToolResult searchProducts(
            @ToolParam(description = "搜索关键词，例如 耳机、手机、连衣裙；可为空", required = false)
            String keyword,
            @ToolParam(description = "排序：0 相关度 / 1 新品 / 2 销量 / 3 价格升 / 4 价格降，缺省 0", required = false)
            Integer sort,
            @ToolParam(description = "页码，从 1 开始，缺省 1", required = false)
            Integer pageNum,
            ToolContext toolContext) {
        long start = System.nanoTime();
        ToolResult result = doSearchProducts(keyword, sort, pageNum, toolContext);
        ToolCallCollector.record(toolContext, "searchProducts",
                ToolCallCollector.args("keyword", Guard.keyword(keyword), "sort", Guard.productSort(sort),
                        "pageNum", Guard.pageNum(pageNum)), result, start);
        return result;
    }

    private ToolResult doSearchProducts(String keyword, Integer sort, Integer pageNum, ToolContext toolContext) {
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
                if (!sellable(p)) {
                    continue;
                }
                items.add(new ProductSearchView.Item(p.id(), p.name(), price(p), money(p.originalPrice()),
                        p.subTitle(), stockHint(p), p.sale()));
            }
            long total = page == null || page.getTotal() == null ? items.size() : page.getTotal();
            String msg = items.isEmpty()
                    ? (raw.isEmpty() ? "没有搜到相关商品" : "搜到的商品都已下架")
                    : "success";
            if (!items.isEmpty()) {
                // 确定性出卡：搜索的首条结果直接组装卡片，不依赖模型是否记得再调一次工具
                collectTopCard(items.get(0).productId(), toolContext);
            }
            return new ToolResult(ToolResult.OK, msg, new ProductSearchView(total, pn, items));
        } catch (Exception e) {
            log.warn("[tool:searchProducts] portal call failed: {}", e.toString());
            return ToolResult.upstreamError();
        }
    }

    @Tool(name = "getProductCardData", description = """
            获取某个商品的卡片数据（实时价格、库存、可用优惠券），**服务端会组装成可展示的卡片**。
            用户明确提到某个商品、或你决定推荐某个商品时调用；reason 用 8 个字以内的短语说明推荐理由。
            商品下架、未审核或无货时会返回失败，此时不要硬推。""")
    public ToolResult getProductCardData(
            @ToolParam(description = "商品 id（来自 searchProducts 的返回）", required = true)
            Long productId,
            @ToolParam(description = "推荐理由，8 个字以内的短语，例如「降噪且便宜」", required = false)
            String reason,
            ToolContext toolContext) {
        long start = System.nanoTime();
        ToolResult result = doGetProductCardData(productId, reason, toolContext);
        ToolCallCollector.record(toolContext, "getProductCardData",
                ToolCallCollector.args("productId", productId, "reason", reason), result, start);
        return result;
    }

    private ToolResult doGetProductCardData(Long productId, String reason, ToolContext toolContext) {
        if (!Guard.positiveId(productId)) {
            return ToolResult.invalidArg("productId 必须是正整数");
        }
        try {
            CommonResult<PortalProductDetail> resp = portal.productDetail(productId);
            if (resp == null) {
                return ToolResult.upstreamError();
            }
            if (resp.getCode() != 200 || resp.getData() == null) {
                return ToolResult.notFound("没有找到这个商品。");
            }
            Optional<ProductCard> card = cardAssembler.assemble(resp.getData(), reason);
            if (card.isEmpty()) {
                return ToolResult.notFound("这个商品已下架、未通过审核或暂时无货，不能推荐给用户。");
            }
            CardCollector collector = ToolContextHolder.cardsOrNull(toolContext);
            if (collector != null) {
                collector.add(card.get());
            }
            return ToolResult.ok(card.get());
        } catch (Exception e) {
            log.warn("[tool:getProductCardData] portal call failed: {}", e.toString());
            return ToolResult.upstreamError();
        }
    }

    /**
     * 为搜索首条结果确定性出卡：额外拉一次详情拿实时价格/券/库存。
     *
     * <p>为什么不等模型再调一次 `getProductCardData`：实测模型经常只调 `searchProducts` 就直接
     * 「已为你推荐」，于是文字有了、卡片没有。出卡是 UI 契约，不该依赖模型的自觉。
     * 详情拉取失败不影响搜索本身（搜索照常返回）。
     */
    private void collectTopCard(Long productId, ToolContext toolContext) {
        CardCollector collector = ToolContextHolder.cardsOrNull(toolContext);
        if (collector == null || collector.size() > 0 || productId == null) {
            return;
        }
        try {
            CommonResult<PortalProductDetail> detail = portal.productDetail(productId);
            if (detail == null || detail.getCode() != 200 || detail.getData() == null) {
                return;
            }
            cardAssembler.assemble(detail.getData(), "搜索结果首选").ifPresent(collector::add);
        } catch (Exception e) {
            log.warn("[tool:searchProducts] top card assemble failed: {}", e.toString());
        }
    }

    /** 搜索结果里只保留在售商品：上架 + 已审核 + 未删除。 */
    private boolean sellable(PortalProduct p) {        if (p == null || p.id() == null) {
            return false;
        }
        return Objects.equals(p.publishStatus(), 1)
                && Objects.equals(p.verifyStatus(), 1)
                && !Objects.equals(p.deleteStatus(), 1);
    }

    /** 有货/无货，不暴露具体库存数字。 */
    private static String stockHint(PortalProduct p) {
        return p.stock() != null && p.stock() > 0 ? "有货" : "无货";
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
