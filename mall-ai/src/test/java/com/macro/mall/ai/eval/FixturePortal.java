package com.macro.mall.ai.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.client.PortalFeignClient;
import com.macro.mall.ai.client.dto.PortalCoupon;
import com.macro.mall.ai.client.dto.PortalOrder;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.common.api.CommonPage;
import com.macro.mall.common.api.CommonResult;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 测试用离线 portal：读取与 Python 评估共享的 {@code fixtures/products.json}，保证两边输入一致。
 * 只实现测试需要的 4 个只读接口；订单接口返回空页（契约用例不依赖订单数据）。
 */
public final class FixturePortal implements PortalFeignClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<Long, PortalProduct> products = new LinkedHashMap<>();
    private final Map<Long, PortalProductDetail> details = new LinkedHashMap<>();
    private final List<Long> order = new ArrayList<>();

    private FixturePortal() {
    }

    public static FixturePortal load() {
        FixturePortal portal = new FixturePortal();
        try (InputStream in = FixturePortal.class.getResourceAsStream("/fixtures/products.json")) {
            if (in == null) {
                throw new IllegalStateException("fixtures/products.json not found on classpath");
            }
            JsonNode root = MAPPER.readTree(in);
            for (JsonNode node : root.path("products")) {
                portal.addProduct(node);
            }
            return portal;
        } catch (IOException e) {
            throw new IllegalStateException("failed to load product fixtures", e);
        }
    }

    private void addProduct(JsonNode node) {
        PortalProduct p = new PortalProduct(
                longOrNull(node.get("id")),
                text(node, "name"),
                text(node, "pic"),
                text(node, "productSn"),
                decimal(node.get("price")),
                decimal(node.get("promotionPrice")),
                decimal(node.get("originalPrice")),
                text(node, "subTitle"),
                intOrNull(node.get("stock")),
                intOrNull(node.get("sale")),
                intOrNull(node.get("publishStatus")),
                intOrNull(node.get("deleteStatus")),
                intOrNull(node.get("verifyStatus")),
                text(node, "serviceIds"),
                text(node, "brandName"),
                text(node, "productCategoryName"));
        List<PortalCoupon> coupons = new ArrayList<>();
        for (JsonNode c : node.path("couponList")) {
            coupons.add(new PortalCoupon(
                    longOrNull(c.get("id")),
                    text(c, "name"),
                    decimal(c.get("amount")),
                    decimal(c.get("minPoint")),
                    date(c.get("startTime")),
                    date(c.get("endTime")),
                    intOrNull(c.get("useType")),
                    text(c, "note")));
        }
        products.put(p.id(), p);
        details.put(p.id(), new PortalProductDetail(p, coupons, List.of()));
        order.add(p.id());
    }

    public PortalProduct product(long id) {
        return products.get(id);
    }

    public PortalProductDetail detail(long id) {
        return details.get(id);
    }

    @Override
    public CommonResult<CommonPage<PortalOrder>> listOrders(String authorization, Integer status,
                                                            Integer pageNum, Integer pageSize) {
        CommonPage<PortalOrder> page = new CommonPage<>();
        page.setTotal(0L);
        page.setList(List.of());
        return CommonResult.success(page);
    }

    @Override
    public CommonResult<PortalOrder> orderDetail(String authorization, Long orderId) {
        return CommonResult.success(null);
    }

    @Override
    public CommonResult<CommonPage<PortalProduct>> searchProducts(String keyword, Long brandId,
                                                                  Long productCategoryId, Integer pageNum,
                                                                  Integer pageSize, Integer sort) {
        List<PortalProduct> matched = new ArrayList<>();
        for (Long id : order) {
            PortalProduct p = products.get(id);
            if (keyword == null || keyword.isBlank() || (p.name() != null && p.name().contains(keyword))) {
                matched.add(p);
            }
        }
        int pn = pageNum == null || pageNum < 1 ? 1 : pageNum;
        int ps = pageSize == null || pageSize < 1 ? 5 : pageSize;
        int from = Math.min((pn - 1) * ps, matched.size());
        int to = Math.min(from + ps, matched.size());
        CommonPage<PortalProduct> page = new CommonPage<>();
        page.setTotal((long) matched.size());
        page.setList(new ArrayList<>(matched.subList(from, to)));
        return CommonResult.success(page);
    }

    @Override
    public CommonResult<PortalProductDetail> productDetail(Long id) {
        PortalProductDetail detail = details.get(id);
        if (detail == null) {
            return CommonResult.failed("product not found: " + id);
        }
        return CommonResult.success(detail);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static Long longOrNull(JsonNode v) {
        return v == null || v.isNull() ? null : v.asLong();
    }

    private static Integer intOrNull(JsonNode v) {
        return v == null || v.isNull() ? null : v.asInt();
    }

    private static BigDecimal decimal(JsonNode v) {
        return v == null || v.isNull() ? null : v.decimalValue();
    }

    private static Date date(JsonNode v) {
        if (v == null || v.isNull()) {
            return null;
        }
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(v.asText());
        } catch (ParseException e) {
            return null;
        }
    }
}
