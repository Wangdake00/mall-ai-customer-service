package com.macro.mall.ai.tools;

import com.macro.mall.ai.audit.ToolCallCollector;
import com.macro.mall.ai.client.PortalFeignClient;
import com.macro.mall.ai.client.dto.PortalOrder;
import com.macro.mall.ai.client.dto.PortalOrderItem;
import com.macro.mall.ai.tools.dto.OrderDetailView;
import com.macro.mall.ai.tools.dto.OrderSummaryView;
import com.macro.mall.ai.tools.support.Guard;
import com.macro.mall.ai.tools.support.TimeText;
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
import java.util.Map;
import java.util.Objects;

/**
 * 订单类只读工具（P1 两个）。
 *
 * <p>共同约束：
 * <ul>
 *   <li>**memberId 永远不从参数读**，只从 Spring AI 的 {@link ToolContext} 取（T3 实测：工具执行线程
 *       与请求线程不保证相同，所以不能只靠 ThreadLocal）；</li>
 *   <li>匿名调用直接返回 {@code login_required}，**不调 portal、不编造**；</li>
 *   <li>任何上游异常都翻译成 {@link ToolResult#upstreamError()}，绝不抛给模型（抛了整轮就 500）。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderQueryTool {

    private static final int PAGE_SIZE = 5;

    private final PortalFeignClient portal;

    @Tool(name = "queryMyOrders", description = """
            查询**当前登录会员自己**的订单列表（不含任何其他会员的订单）。
            当用户问「我的订单」「最近买了什么」「有没有待发货的」时调用。
            status 取值：-1 全部（默认）、0 待付款、1 待发货、2 已发货、3 已完成、4 已关闭。
            不要臆造订单号或状态，只能引用返回值。""")
    public ToolResult queryMyOrders(
            @ToolParam(description = "订单状态筛选：-1 全部 / 0 待付款 / 1 待发货 / 2 已发货 / 3 已完成 / 4 已关闭，缺省 -1", required = false)
            Integer status,
            @ToolParam(description = "页码，从 1 开始，缺省 1", required = false)
            Integer pageNum,
            ToolContext toolContext) {
        long start = System.nanoTime();
        ToolResult result = doQueryMyOrders(status, pageNum, toolContext);
        ToolCallCollector.record(toolContext, "queryMyOrders",
                ToolCallCollector.args("status", status, "pageNum", pageNum), result, start);
        return result;
    }

    private ToolResult doQueryMyOrders(Integer status, Integer pageNum, ToolContext toolContext) {
        ToolContextHolder.Context ctx = ToolContextHolder.from(toolContext);
        if (!ctx.loggedIn()) {
            return ToolResult.loginRequired();
        }
        String authorization = ctx.authorization();
        if (authorization == null || authorization.isBlank()) {
            // 有 memberId 却没有原始 token，说明上下文不完整，宁可让用户重登也不要盲调
            return ToolResult.loginRequired();
        }

        int st = Guard.orderStatus(status);
        int pn = Guard.pageNum(pageNum);
        try {
            CommonResult<CommonPage<PortalOrder>> resp = portal.listOrders(authorization, st, pn, PAGE_SIZE);
            if (resp == null) {
                return ToolResult.upstreamError();
            }
            if (resp.getCode() != 200) {
                log.warn("[tool:queryMyOrders] portal code={}, msg={}", resp.getCode(), resp.getMessage());
                return ToolResult.upstreamError();
            }
            CommonPage<PortalOrder> page = resp.getData();
            List<PortalOrder> orders = page == null || page.getList() == null ? List.of() : page.getList();
            List<OrderSummaryView> views = new ArrayList<>(orders.size());
            for (PortalOrder o : orders) {
                views.add(new OrderSummaryView(o.id(), o.orderSn(), o.status(),
                        Guard.orderStatusLabel(o.status()), money(o.totalAmount()), TimeText.of(o.createTime())));
            }
            long total = page == null || page.getTotal() == null ? views.size() : page.getTotal();
            String msg = views.isEmpty() ? "该状态下没有订单" : "success";
            return new ToolResult(ToolResult.OK, msg,
                    Map.of("total", total, "pageNum", pn, "orders", views));
        } catch (Exception e) {
            log.warn("[tool:queryMyOrders] portal call failed: {}", e.toString());
            return ToolResult.upstreamError();
        }
    }

    @Tool(name = "queryOrderDetail", description = """
            查询**当前登录会员自己**的某一笔订单详情（状态、金额、商品、物流、脱敏后的收货信息）。
            需要用户提供订单号或订单 id；只知道订单号时先用 queryMyOrders 找到对应订单再查详情。
            不要说出未返回的字段（如未返回物流单号就是没有）。""")
    public ToolResult queryOrderDetail(
            @ToolParam(description = "订单 id（不是订单号）；来自 queryMyOrders 的返回", required = true)
            Long orderId,
            ToolContext toolContext) {
        long start = System.nanoTime();
        ToolResult result = doQueryOrderDetail(orderId, toolContext);
        ToolCallCollector.record(toolContext, "queryOrderDetail",
                ToolCallCollector.args("orderId", orderId), result, start);
        return result;
    }

    private ToolResult doQueryOrderDetail(Long orderId, ToolContext toolContext) {
        ToolContextHolder.Context ctx = ToolContextHolder.from(toolContext);
        if (!ctx.loggedIn()) {
            return ToolResult.loginRequired();
        }
        if (!Guard.positiveId(orderId)) {
            return ToolResult.invalidArg("orderId 必须是正整数");
        }
        String authorization = ctx.authorization();
        if (authorization == null || authorization.isBlank()) {
            return ToolResult.loginRequired();
        }

        try {
            CommonResult<PortalOrder> resp = portal.orderDetail(authorization, orderId);
            if (resp == null) {
                return ToolResult.upstreamError();
            }
            if (resp.getCode() != 200 || resp.getData() == null) {
                return ToolResult.notFound("没有找到这笔订单，或它不属于当前账号。");
            }
            PortalOrder detail = resp.getData();
            // 双重校验：portal 内部已校验归属，这里再比一次 memberId，防止上游校验被误改
            if (detail.memberId() != null && !Objects.equals(detail.memberId(), ctx.memberId())) {
                log.warn("[tool:queryOrderDetail] ownership mismatch: token member={}, order member={}",
                        ctx.memberId(), detail.memberId());
                return ToolResult.fail(ToolResult.FORBIDDEN, "这笔订单不属于当前账号，不能查看。");
            }
            return ToolResult.ok(toView(detail));
        } catch (Exception e) {
            log.warn("[tool:queryOrderDetail] portal call failed: {}", e.toString());
            return ToolResult.upstreamError();
        }
    }

    private OrderDetailView toView(PortalOrder o) {
        List<OrderDetailView.Item> items = new ArrayList<>();
        if (o.orderItemList() != null) {
            for (PortalOrderItem i : o.orderItemList()) {
                items.add(new OrderDetailView.Item(i.productId(), i.productName(),
                        i.productQuantity(), money(i.productPrice())));
            }
        }
        return new OrderDetailView(o.id(), o.orderSn(), o.status(), Guard.orderStatusLabel(o.status()),
                money(o.totalAmount()), money(o.payAmount()),
                TimeText.of(o.createTime()), TimeText.of(o.paymentTime()), TimeText.of(o.deliveryTime()),
                Guard.maskName(o.receiverName()), Guard.maskPhone(o.receiverPhone()), joinAddress(o),
                o.deliveryCompany(), o.deliverySn(), items);
    }

    private String joinAddress(PortalOrder o) {
        StringBuilder sb = new StringBuilder();
        for (String part : new String[]{o.receiverCity(), o.receiverRegion(), o.receiverDetailAddress()}) {
            if (part != null && !part.isBlank()) {
                sb.append(part);
            }
        }
        return sb.toString();
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

}
