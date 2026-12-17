package com.macro.mall.ai.handoff;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.audit.ToolCallCollector;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.session.SessionContext;
import com.macro.mall.ai.session.SessionService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T7 留言工单：bot-only 话术、服务时间 eta、主动转人工复用/明确转人工新建、
 * 通知失败不影响工单、归属校验、落盘回读、五段式交接单。
 */
class HandoffServiceTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @TempDir
    Path tmp;

    private AiProperties props() {
        AiProperties props = new AiProperties();
        props.getAudit().setLogPath("");
        props.getHandoff().setStorePath(tmp.resolve("handoff-tickets.jsonl").toString());
        props.getHandoff().setNotifyWebhookUrl("");
        return props;
    }

    private static Map<String, Object> digest(String request) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("user_request", request);
        d.put("collected", Map.of("session_id", "s1"));
        d.put("system_findings", List.of(Map.of("route", "faq", "code", 0)));
        d.put("escalation_reason", "知识库未检索到可靠依据");
        d.put("recommended_next_step", "人工客服核对问题");
        return d;
    }

    @Test
    void inServiceHoursCreatesBotOnlyTicketWithEtaAndQueryUrl() throws Exception {
        AiProperties props = props();
        // 2026-12-17 02:00Z = 上海 10:00，在 09:00-21:00 服务时间内
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), SHANGHAI);
        HandoffService service = new HandoffService(props, new ObjectMapper(), clock);

        HandoffResult result = service.handoff(null, "s1", "no_retrieval_hit", digest("帮我看看这个怎么退"), null);

        assertTrue(result.ticketId().startsWith("tk_"), result.ticketId());
        assertEquals(35, result.ticketId().length());
        assertEquals("2 小时内", result.eta());
        assertEquals("/mall-ai/handoff/" + result.ticketId(), result.queryUrl());
        assertEquals(HandoffService.NOTIFY_SKIPPED, result.notifyStatus());
        assertFalse(result.reused());
        assertTrue(result.message().contains("已记录你的问题（工单号 " + result.ticketId() + "）"), result.message());
        assertTrue(result.message().contains("我们会在2 小时内回复"), result.message());
        assertTrue(result.message().contains("你可以用工单号随时查询进度"), result.message());
        assertFalse(result.message().contains("正在为您转接"), result.message());

        // 落盘 JSONL 可读
        Path store = Path.of(props.getHandoff().getStorePath());
        assertTrue(Files.exists(store));
        List<String> lines = Files.readAllLines(store, StandardCharsets.UTF_8);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains(result.ticketId()));
        assertTrue(lines.get(0).contains("\"status\":\"OPEN\""));
        assertTrue(lines.get(0).contains("\"notify_status\":\"SKIPPED\""));

        Optional<HandoffTicket> owned = service.findOwned(result.ticketId(), null, "s1");
        assertTrue(owned.isPresent());
        Map<String, Object> view = service.view(owned.get());
        assertEquals(result.ticketId(), view.get("ticket_id"));
        assertEquals("OPEN", view.get("status"));
        assertEquals("no_retrieval_hit", view.get("reason"));
        assertEquals("2 小时内", view.get("eta"));
        assertEquals(result.queryUrl(), view.get("query_url"));
        assertNotNull(view.get("context_digest"));
        assertFalse(view.containsKey("notify_status"));
    }

    @Test
    void offHoursUsesOfflineReplyAndBotOnlyWording() {
        AiProperties props = props();
        // 2026-12-17 13:00Z = 上海 21:00，服务时间外
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T13:00:00Z"), SHANGHAI);
        HandoffService service = new HandoffService(props, new ObjectMapper(), clock);

        HandoffResult result = service.handoff(null, "s2", "no_retrieval_hit", digest("晚上有人吗"), null);

        assertEquals("下一个工作日 12:00 前", result.eta());
        assertTrue(result.message().contains("当前为非服务时间，我们会在下一个工作日 12:00 前回复。"), result.message());
        assertFalse(result.message().contains("正在为您转接"), result.message());
    }

    @Test
    void proactiveHandoffReusesTicketWithinWindowButExplicitCreatesNewOne() {
        AiProperties props = props();
        MutableClock clock = new MutableClock(Instant.parse("2026-12-17T02:00:00Z"), SHANGHAI);
        SessionService sessions = new SessionService(props, clock);
        HandoffService service = new HandoffService(props, new ObjectMapper(), clock);
        SessionContext session = sessions.open("s_reuse", null);

        HandoffResult first = service.handoff(null, "s_reuse", "no_retrieval_hit", digest("问题一"), session);
        HandoffResult second = service.handoff(null, "s_reuse", "no_retrieval_hit", digest("问题一"), session);
        assertEquals(first.ticketId(), second.ticketId());
        assertTrue(second.reused());
        assertTrue(second.message().contains("无需重复提交"), second.message());
        assertEquals(1, service.ticketCount());

        // 用户明确要求转人工：立即新建，不复用
        clock.set(Instant.parse("2026-12-17T02:05:00Z"));
        HandoffResult explicit = service.handoff(null, "s_reuse", "user_requested", digest("转人工"), session);
        assertNotEquals(first.ticketId(), explicit.ticketId());
        assertFalse(explicit.reused());
        assertEquals(2, service.ticketCount());

        // 复用窗口过期后，主动转人工重新建单
        SessionContext other = sessions.open("s_window", null);
        HandoffResult before = service.handoff(null, "s_window", "no_retrieval_hit", digest("问题二"), other);
        clock.set(Instant.parse("2026-12-17T02:36:00Z")); // +31 分钟 > reuseWindowMinutes=30
        HandoffResult after = service.handoff(null, "s_window", "no_retrieval_hit", digest("问题二"), other);
        assertNotEquals(before.ticketId(), after.ticketId());
        assertFalse(after.reused());
        assertEquals(4, service.ticketCount());
    }

    @Test
    void ownershipIsCheckedForMemberAndAnonymousTickets() throws Exception {
        AiProperties props = props();
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), SHANGHAI);
        HandoffService service = new HandoffService(props, new ObjectMapper(), clock);

        HandoffResult memberTicket = service.handoff(1L, "s_member", "user_requested", digest("我的订单"), null);
        assertTrue(service.findOwned(memberTicket.ticketId(), 1L, null).isPresent());
        assertTrue(service.findOwned(memberTicket.ticketId(), 1L, "s_member").isPresent());
        // 其他会员即使知道工单号/会话号也查不到
        assertTrue(service.findOwned(memberTicket.ticketId(), 2L, "s_member").isEmpty());
        assertTrue(service.findOwned(memberTicket.ticketId(), null, "s_member").isEmpty());

        // 匿名工单只能凭创建时的 sessionId 查
        HandoffResult anonTicket = service.handoff(null, "s_anon", "no_retrieval_hit", digest("匿名留言"), null);
        assertTrue(service.findOwned(anonTicket.ticketId(), null, "s_anon").isPresent());
        assertTrue(service.findOwned(anonTicket.ticketId(), null, "s_other").isEmpty());
        assertTrue(service.findOwned(anonTicket.ticketId(), null, null).isEmpty());
        // 伪造/不存在的工单号
        assertTrue(service.findOwned("tk_forged", null, "s_anon").isEmpty());
        assertTrue(service.findOwned(null, 1L, "s_anon").isEmpty());
    }

    @Test
    void webhookNotifiedAndFailureOnlyMarksStatus() throws Exception {
        AtomicReference<String> received = new AtomicReference<>();
        HttpServer okServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        okServer.createContext("/hook", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        okServer.start();
        HttpServer failServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        failServer.createContext("/hook", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        failServer.start();
        try {
            AiProperties okProps = props();
            okProps.getHandoff().setStorePath(tmp.resolve("ok.jsonl").toString());
            okProps.getHandoff().setNotifyWebhookUrl("http://127.0.0.1:" + okServer.getAddress().getPort() + "/hook");
            HandoffService okService = new HandoffService(okProps, new ObjectMapper(),
                    Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), SHANGHAI));
            HandoffResult sent = okService.handoff(null, "s_ok", "no_retrieval_hit", digest("通知测试"), null);
            assertEquals(HandoffService.NOTIFY_SENT, sent.notifyStatus());
            assertNotNull(received.get());
            assertTrue(received.get().contains(sent.ticketId()));
            assertTrue(received.get().contains("通知测试"));
            assertEquals("SENT", okService.findOwned(sent.ticketId(), null, "s_ok").orElseThrow().getNotifyStatus());

            AiProperties failProps = props();
            failProps.getHandoff().setStorePath(tmp.resolve("fail.jsonl").toString());
            failProps.getHandoff().setNotifyWebhookUrl("http://127.0.0.1:" + failServer.getAddress().getPort() + "/hook");
            HandoffService failService = new HandoffService(failProps, new ObjectMapper(),
                    Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), SHANGHAI));
            HandoffResult failed = failService.handoff(null, "s_fail", "no_retrieval_hit", digest("通知失败"), null);
            assertEquals(HandoffService.NOTIFY_FAILED, failed.notifyStatus());
            // 通知失败不影响工单创建与查询
            assertTrue(failed.ticketId().startsWith("tk_"));
            assertTrue(failService.findOwned(failed.ticketId(), null, "s_fail").isPresent());
            assertEquals("FAILED", failService.findOwned(failed.ticketId(), null, "s_fail").orElseThrow().getNotifyStatus());
        } finally {
            okServer.stop(0);
            failServer.stop(0);
        }
    }

    @Test
    void ticketsAreReloadedFromStoreAfterRestart() {
        AiProperties props = props();
        props.getHandoff().setReuseWindowMinutes(0); // 避免复用干扰
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), SHANGHAI);
        HandoffService first = new HandoffService(props, new ObjectMapper(), clock);
        HandoffResult result = first.handoff(1L, "s_reload", "user_requested", digest("重启后还能查"), null);

        HandoffService reloaded = new HandoffService(props, new ObjectMapper(), clock);
        reloaded.loadExisting();
        assertTrue(reloaded.findOwned(result.ticketId(), 1L, null).isPresent());
        assertEquals("重启后还能查", reloaded.findOwned(result.ticketId(), 1L, null).orElseThrow()
                .getContextDigest().get("user_request"));
    }

    @Test
    void digestContainsFivePartsIncludingToolFindings() {
        AgentState state = new AgentState();
        state.setSessionId("s_digest");
        state.setMessage("订单 202612070001 一直未发货");
        state.setMemberId(1L);
        state.setIntent("assistant");
        state.setHandoff(true);
        state.setReasonCode("complaint");
        ToolCallCollector collector = new ToolCallCollector();
        collector.record("queryOrderDetail", Map.of("orderId", 202612070001L), 0, 35);
        state.setToolCalls(collector);

        Map<String, Object> digest = HandoffDigest.build(state, "complaint");
        assertEquals(List.of("user_request", "collected", "system_findings", "escalation_reason", "recommended_next_step"),
                List.copyOf(digest.keySet()));
        assertEquals("订单 202612070001 一直未发货", digest.get("user_request"));
        @SuppressWarnings("unchecked")
        Map<String, Object> collected = (Map<String, Object>) digest.get("collected");
        assertEquals(1L, collected.get("member_id"));
        assertEquals("s_digest", collected.get("session_id"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> findings = (List<Map<String, Object>>) digest.get("system_findings");
        assertEquals("queryOrderDetail", findings.get(0).get("tool"));
        assertEquals(0, findings.get(0).get("code"));
        assertTrue(String.valueOf(digest.get("escalation_reason")).contains("投诉"));

        // 没有工具调用时也要给出路由/检索层面的发现
        AgentState faq = new AgentState();
        faq.setMessage("完全无关问题");
        faq.setIntent("faq");
        faq.setReasonCode("no_retrieval_hit");
        Map<String, Object> faqDigest = HandoffDigest.build(faq, "no_retrieval_hit");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> faqFindings = (List<Map<String, Object>>) faqDigest.get("system_findings");
        assertEquals("faq", faqFindings.get(0).get("route"));
        assertEquals(0, faqFindings.get(0).get("code"));
        assertTrue(String.valueOf(faqDigest.get("escalation_reason")).contains("知识库"));
    }

    private static final class MutableClock extends Clock {
        private volatile Instant instant;
        private final ZoneId zone;

        MutableClock(Instant instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
