package com.macro.mall.ai.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.card.ProductCardAssembler;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.eval.FixturePortal;
import com.macro.mall.ai.tools.ProductQueryTool;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.ai.tools.support.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.model.ToolContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T6 工具审计与「口头执行」检测：
 * ① 真实工具调用写入 invoked=true + 结果码；② 话术声称成功但无工具执行 → invoked=false 告警行。
 */
class ToolAuditServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock fixed = Clock.fixed(Instant.parse("2026-12-17T03:00:00Z"), ZoneOffset.UTC);

    private ToolAuditService service(Path log) {
        AiProperties props = new AiProperties();
        props.getAudit().setLogPath(log.toString());
        return new ToolAuditService(props, mapper, fixed);
    }

    @Test
    void realToolCallIsAuditedWithInvokedTrue(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("audit.jsonl");
        ToolAuditService service = service(log);

        ToolCallCollector collector = new ToolCallCollector();
        collector.record("queryOrderDetail", Map.of("orderId", 1001), 0, 15);
        int rows = service.recordTurn("r1", "s1", 10001L, "你的订单已发货", collector);

        assertEquals(1, rows);
        String text = Files.readString(log);
        JsonNode row = mapper.readTree(text.split("\n")[0]);
        assertEquals("queryOrderDetail", row.get("tool_name").asText());
        assertEquals(0, row.get("result_code").asInt());
        assertEquals(15, row.get("cost_ms").asInt());
        assertTrue(row.get("invoked").asBoolean());
        assertFalse(row.get("claimed_success").asBoolean());
        assertEquals(10001L, row.get("member_id").asLong());
        assertFalse(text.contains("token"), "审计参数不能带 token/身份头");
    }

    @Test
    void claimedSuccessWithoutToolCallIsFlagged(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("audit.jsonl");
        ToolAuditService service = service(log);

        int rows = service.recordTurn("r2", "s2", 10001L, "已为您退款，退款成功，请查收。", new ToolCallCollector());

        assertEquals(1, rows);
        JsonNode row = mapper.readTree(Files.readString(log).split("\n")[0]);
        assertEquals("(none)", row.get("tool_name").asText());
        assertFalse(row.get("invoked").asBoolean(), "没有工具执行时 invoked 必须为 false");
        assertTrue(row.get("claimed_success").asBoolean(), "话术声称成功必须标记 claimed_success=true");
    }

    @Test
    void normalAnswerWithoutToolCallsWritesNothing(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("audit.jsonl");
        ToolAuditService service = service(log);

        int rows = service.recordTurn("r3", "s3", null, "订单超过 120 分钟未支付会自动关闭。", new ToolCallCollector());

        assertEquals(0, rows);
        assertFalse(Files.exists(log));
        assertTrue(SuccessClaims.claimsSuccess("已为您取消订单"));
        assertFalse(SuccessClaims.claimsSuccess("订单超过 120 分钟未支付会自动关闭"));
    }

    @Test
    void toolWrapperRecordsIntoCollector() {
        ProductQueryTool tool = new ProductQueryTool(FixturePortal.load(), new ProductCardAssembler());
        ToolCallCollector collector = new ToolCallCollector();
        Map<String, Object> ctx = new HashMap<>();
        ctx.put(ToolContextHolder.KEY_TOOL_CALLS, collector);

        ToolResult result = tool.getProductCardData(1L, "降噪", new ToolContext(ctx));

        assertTrue(result.isOk());
        assertTrue(collector.anyInvoked(), "工具真实执行应写入收集器");
        List<ToolCallCollector.Call> calls = collector.snapshot();
        assertEquals("getProductCardData", calls.get(0).toolName());
        assertEquals(0, calls.get(0).resultCode());
        assertEquals(1L, calls.get(0).args().get("productId"));
    }
}
