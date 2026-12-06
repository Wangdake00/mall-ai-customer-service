package com.macro.mall.ai.tools;

import com.macro.mall.ai.client.PortalFeignClient;
import com.macro.mall.ai.client.dto.PortalOrder;
import com.macro.mall.ai.client.dto.PortalOrderItem;
import com.macro.mall.ai.tools.dto.OrderDetailView;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.ai.tools.support.ToolResult;
import com.macro.mall.common.api.CommonPage;
import com.macro.mall.common.api.CommonResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ToolContext;

import java.math.BigDecimal;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 订单工具的确定性断言：不碰真实 portal、不碰模型。
 *
 * <p>覆盖的正是最容易线上出事、而模型自己测不出来的几条：匿名拦截、参数越界、
 * 上游失败不抛异常、订单归属校验、身份只从服务端上下文取。
 */
class OrderQueryToolTest {

    private PortalFeignClient portal;
    private OrderQueryTool tool;

    @BeforeEach
    void setUp() {
        portal = mock(PortalFeignClient.class);
        tool = new OrderQueryTool(portal);
    }

    @AfterEach
    void tearDown() {
        ToolContextHolder.clear();
    }

    /** 模拟 Spring AI 传入的 ToolContext（身份走这里，不走工具参数）。 */
    private ToolContext ctx(Long memberId) {
        Map<String, Object> map = new HashMap<>();
        if (memberId != null) {
            map.put(ToolContextHolder.KEY_MEMBER_ID, memberId);
            map.put(ToolContextHolder.KEY_AUTHORIZATION, "Bearer token-abc");
        }
        return new ToolContext(map);
    }

    @Test
    void anonymousGetsLoginRequiredAndNeverCallsPortal() {
        ToolResult result = tool.queryMyOrders(-1, 1, ctx(null));

        assertEquals(ToolResult.LOGIN_REQUIRED, result.code());
        verify(portal, never()).listOrders(anyString(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void outOfRangeStatusIsClampedToAll() {
        CommonPage<PortalOrder> page = new CommonPage<>();
        page.setTotal(0L);
        page.setList(List.of());
        when(portal.listOrders(eq("Bearer token-abc"), eq(-1), eq(1), eq(5)))
                .thenReturn(CommonResult.success(page));

        ToolResult result = tool.queryMyOrders(99, 0, ctx(10001L));

        assertTrue(result.isOk());
        // 校验真正发给 portal 的参数：99 → -1，0 → 1
        verify(portal).listOrders("Bearer token-abc", -1, 1, 5);
    }

    @Test
    void upstreamFailureIsReturnedAsToolResultNotException() {
        when(portal.listOrders(anyString(), anyInt(), anyInt(), anyInt()))
                .thenThrow(new RuntimeException("connect timed out"));

        ToolResult result = tool.queryMyOrders(-1, 1, ctx(10001L));

        assertEquals(ToolResult.UPSTREAM_ERROR, result.code());
        assertFalse(result.isOk());
    }

    @Test
    void orderOfAnotherMemberIsForbidden() {
        PortalOrder others = new PortalOrder(9L, 20002L, "SN-9", 2, new BigDecimal("99.00"),
                new BigDecimal("99.00"), new Date(), null, null, null, "顺丰", "SF1",
                "李四", "13900000000", "深圳市", "南山区", "科技园 1 号", null, List.of());
        when(portal.orderDetail("Bearer token-abc", 9L)).thenReturn(CommonResult.success(others));

        ToolResult result = tool.queryOrderDetail(9L, ctx(10001L));

        assertEquals(ToolResult.FORBIDDEN, result.code());
    }

    @Test
    void detailIsMappedAndSensitiveFieldsMasked() {
        PortalOrder order = new PortalOrder(9L, 10001L, "SN-9", 2, new BigDecimal("99.50"),
                new BigDecimal("95.50"), new Date(), new Date(), null, null, "顺丰", "SF123",
                "张三", "13812345678", "深圳市", "南山区", "科技园 1 号", null,
                List.of(new PortalOrderItem(1L, "小米耳机", 2, new BigDecimal("49.75"),
                        new BigDecimal("99.50"), "颜色:白")));
        when(portal.orderDetail("Bearer token-abc", 9L)).thenReturn(CommonResult.success(order));

        ToolResult result = tool.queryOrderDetail(9L, ctx(10001L));

        assertTrue(result.isOk());
        OrderDetailView view = assertInstanceOf(OrderDetailView.class, result.data());
        assertEquals("张*", view.receiverName());
        assertEquals("138****5678", view.receiverPhone());
        assertEquals("深圳市南山区科技园 1 号", view.receiverAddress());
        assertEquals("已发货", view.statusLabel());
        assertEquals(1, view.items().size());
        assertEquals("小米耳机", view.items().get(0).name());
    }

    @Test
    void missingOrderReturnsNotFound() {
        when(portal.orderDetail("Bearer token-abc", 404L))
                .thenReturn(CommonResult.failed("订单不存在"));

        ToolResult result = tool.queryOrderDetail(404L, ctx(10001L));

        assertEquals(ToolResult.NOT_FOUND, result.code());
    }

    @Test
    void invalidOrderIdIsRejectedBeforeCallingPortal() {
        ToolResult result = tool.queryOrderDetail(0L, ctx(10001L));

        assertEquals(ToolResult.INVALID_ARG, result.code());
        verify(portal, never()).orderDetail(anyString(), anyLong());
    }

    @Test
    void orderListIsMappedToCompactView() {
        PortalOrder order = new PortalOrder(9L, 10001L, "SN-9", 2, new BigDecimal("99.50"),
                null, new Date(), null, null, null, null, null,
                null, null, null, null, null, null, null);
        CommonPage<PortalOrder> page = new CommonPage<>();
        page.setTotal(1L);
        page.setList(List.of(order));
        when(portal.listOrders(anyString(), anyInt(), anyInt(), anyInt()))
                .thenReturn(CommonResult.success(page));

        ToolResult result = tool.queryMyOrders(-1, 1, ctx(10001L));

        assertTrue(result.isOk());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = assertInstanceOf(Map.class, result.data());
        assertEquals(1L, data.get("total"));
        ArgumentCaptor<String> authCaptor = ArgumentCaptor.forClass(String.class);
        verify(portal).listOrders(authCaptor.capture(), anyInt(), anyInt(), anyInt());
        assertEquals("Bearer token-abc", authCaptor.getValue());
    }

    /**
     * 兜底路径：调用方没给 ToolContext（例如非 ChatClient 调用）时，退回 ThreadLocal。
     */
    @Test
    void fallsBackToThreadLocalWhenToolContextMissing() {
        ToolContextHolder.set(new ToolContextHolder.Context(10001L, "Bearer token-abc"));
        CommonPage<PortalOrder> page = new CommonPage<>();
        page.setTotal(0L);
        page.setList(List.of());
        when(portal.listOrders(anyString(), anyInt(), anyInt(), anyInt()))
                .thenReturn(CommonResult.success(page));

        ToolResult result = tool.queryMyOrders(-1, 1, null);

        assertTrue(result.isOk());
    }

}
