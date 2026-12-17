package com.macro.mall.ai.handoff;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.common.api.CommonResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 工单查询接口：只返回本会员/本会话的工单，伪造或越权统一返回同一失败提示。
 */
class HandoffControllerTest {

    @TempDir
    Path tmp;

    @Test
    void returnsTicketOnlyToOwner() {
        AiProperties props = new AiProperties();
        props.getHandoff().setStorePath(tmp.resolve("tickets.jsonl").toString());
        props.getHandoff().setNotifyWebhookUrl("");
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        HandoffService service = new HandoffService(props, new ObjectMapper(), clock);
        HandoffController controller = new HandoffController(service);

        Map<String, Object> digest = Map.of("user_request", "查订单", "collected", Map.of(),
                "system_findings", java.util.List.of(), "escalation_reason", "用户投诉",
                "recommended_next_step", "人工跟进");
        HandoffResult memberTicket = service.handoff(7L, "s_member", "complaint", digest, null);
        HandoffResult anonTicket = service.handoff(null, "s_anon", "no_retrieval_hit", digest, null);

        CommonResult<Map<String, Object>> owner = controller.query(memberTicket.ticketId(), null, 7L);
        assertEquals(200, owner.getCode());
        assertNotNull(owner.getData());
        assertEquals(memberTicket.ticketId(), owner.getData().get("ticket_id"));

        // 其他会员 / 伪造工单号：失败且不泄露工单内容
        CommonResult<Map<String, Object>> other = controller.query(memberTicket.ticketId(), "s_member", 8L);
        assertEquals(500, other.getCode());
        assertEquals(HandoffController.NOT_FOUND_MESSAGE, other.getMessage());
        assertNull(other.getData());
        CommonResult<Map<String, Object>> forged = controller.query("tk_forged", "s_member", 7L);
        assertEquals(500, forged.getCode());
        assertNull(forged.getData());

        // 匿名工单必须带创建时的 sessionId
        CommonResult<Map<String, Object>> anonOk = controller.query(anonTicket.ticketId(), "s_anon", null);
        assertEquals(200, anonOk.getCode());
        assertNotNull(anonOk.getData());
        CommonResult<Map<String, Object>> anonWrong = controller.query(anonTicket.ticketId(), "s_guess", null);
        assertEquals(500, anonWrong.getCode());
        assertNull(anonWrong.getData());
    }
}
