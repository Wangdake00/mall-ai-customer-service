package com.macro.mall.ai.handoff;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.session.SessionContext;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 转人工留言工单（设计 5.5.2 / 手册 Step 6.5，P1 最小闭环）。
 *
 * <p>链路：触发升级 → 生成 {@code tk_<32hex>} → 落 JSONL（字段对齐 {@code ai_handoff_ticket}）
 * → webhook 通知（失败只记 {@code notify_status}，不影响用户拿到工单号）→ 返回 bot-only 话术 +
 * eta + query_url。用户可凭 {@code GET /mall-ai/handoff/{ticketId}} 查询，只能看到本会员 /
 * 本会话的工单。
 *
 * <p><b>频控</b>：同一会话短时间内再次主动触发转人工时复用已有工单（不重复建单、不重复通知）；
 * 用户明确说「转人工」（reason=user_requested）则立即新建工单。
 *
 * <p><b>话术红线</b>：没有人工坐席系统，禁止说「正在为您转接人工，请稍候」；只承诺
 * 「已记录，会在某时限前回复」。
 */
@Slf4j
@Service
public class HandoffService {

    public static final String STATUS_OPEN = "OPEN";
    public static final String NOTIFY_SENT = "SENT";
    public static final String NOTIFY_FAILED = "FAILED";
    public static final String NOTIFY_SKIPPED = "SKIPPED";
    public static final String REASON_USER_REQUESTED = "user_requested";

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Map<String, HandoffTicket> tickets = new ConcurrentHashMap<>();

    public HandoffService(AiProperties properties, ObjectMapper objectMapper, Clock clock) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /** 启动时回读已落盘的工单，保证进程重启后已给的工单号仍可查。 */
    @PostConstruct
    void loadExisting() {
        String path = properties.getHandoff().getStorePath();
        if (path == null || path.isBlank()) {
            return;
        }
        Path file = Path.of(path);
        if (!Files.exists(file)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line == null || line.isBlank()) {
                    continue;
                }
                try {
                    HandoffTicket t = objectMapper.readValue(line, new TypeReference<HandoffTicket>() {
                    });
                    if (t.getTicketId() != null) {
                        tickets.put(t.getTicketId(), t);
                    }
                } catch (Exception ignored) {
                    // 单行损坏不影响其他工单
                }
            }
        } catch (Exception e) {
            log.warn("[handoff] load tickets failed, path={}, error={}", path, e.toString());
        }
    }

    /**
     * 创建（或复用）留言工单。
     *
     * @param memberId 可空（匿名也能留言）
     * @param sessionId 必填，用于归属校验与频控
     * @param reason    no_retrieval_hit / prompt_injection / complaint / user_requested / model_error
     * @param digest    五段式交接单
     * @param session   当前会话上下文（用于主动转人工复用窗口），可空
     */
    public synchronized HandoffResult handoff(Long memberId, String sessionId, String reason,
                                              Map<String, Object> digest, SessionContext session) {
        long now = clock.millis();
        String normalizedReason = (reason == null || reason.isBlank()) ? "unknown" : reason;
        boolean explicit = REASON_USER_REQUESTED.equals(normalizedReason);

        // 主动转人工频控：同一会话在窗口内已有工单 → 复用，不重复建单/重复通知
        if (!explicit && session != null && session.lastTicketId() != null
                && session.lastHandoffProactive()
                && now - session.lastTicketAt() <= reuseWindowMillis()) {
            HandoffTicket existing = tickets.get(session.lastTicketId());
            if (existing != null) {
                Instant createdAt = parseInstant(existing.getCreatedAt());
                String eta = etaText(createdAt);
                return new HandoffResult(existing.getTicketId(), eta, queryUrl(existing.getTicketId()),
                        reuseMessage(existing.getTicketId()), true, existing.getNotifyStatus());
            }
        }

        String ticketId = "tk_" + UUID.randomUUID().toString().replace("-", "");
        Instant createdAt = Instant.ofEpochMilli(now);
        HandoffTicket ticket = new HandoffTicket();
        ticket.setTicketId(ticketId);
        ticket.setSessionId(sessionId == null ? "" : sessionId);
        ticket.setMemberId(memberId);
        ticket.setReason(normalizedReason);
        ticket.setContextDigest(digest == null ? new LinkedHashMap<>() : new LinkedHashMap<>(digest));
        ticket.setStatus(STATUS_OPEN);
        ticket.setNotifyStatus(NOTIFY_SKIPPED);
        ticket.setCreatedAt(createdAt.toString());
        tickets.put(ticketId, ticket);

        // 先入内存/落盘，再通知：通知失败只改 notify_status，用户仍拿到并查到工单
        ticket.setNotifyStatus(notify(ticket));
        append(ticket);

        if (session != null) {
            session.recordTicket(ticketId, now, !explicit);
        }
        String eta = etaText(createdAt);
        log.info("[handoff] created ticketId={}, sessionId={}, reason={}, notifyStatus={}",
                ticketId, sessionId, normalizedReason, ticket.getNotifyStatus());
        return new HandoffResult(ticketId, eta, queryUrl(ticketId),
                createdMessage(ticketId, createdAt), false, ticket.getNotifyStatus());
    }

    /**
     * 按归属查询工单：实名工单只允许同 member_id；匿名工单只允许携带创建时的 session_id（防遍历 tk_）。
     */
    public Optional<HandoffTicket> findOwned(String ticketId, Long memberId, String sessionId) {
        if (ticketId == null || ticketId.isBlank()) {
            return Optional.empty();
        }
        HandoffTicket t = tickets.get(ticketId.trim());
        if (t == null) {
            return Optional.empty();
        }
        if (t.getMemberId() != null) {
            return t.getMemberId().equals(memberId) ? Optional.of(t) : Optional.empty();
        }
        if (sessionId != null && !sessionId.isBlank() && sessionId.equals(t.getSessionId())) {
            return Optional.of(t);
        }
        return Optional.empty();
    }

    /** 工单对外视图（不暴露 notify_status 内部运维字段）。 */
    public Map<String, Object> view(HandoffTicket t) {
        Instant createdAt = parseInstant(t.getCreatedAt());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ticket_id", t.getTicketId());
        data.put("status", t.getStatus());
        data.put("reason", t.getReason());
        data.put("created_at", t.getCreatedAt());
        data.put("closed_at", t.getClosedAt());
        data.put("eta", etaText(createdAt));
        data.put("query_url", queryUrl(t.getTicketId()));
        data.put("context_digest", t.getContextDigest());
        return data;
    }

    /** 已创建工单数（测试/观测用）。 */
    public int ticketCount() {
        return tickets.size();
    }

    String createdMessage(String ticketId, Instant createdAt) {
        String eta = etaText(createdAt);
        String when = inServiceHours(createdAt)
                ? "我们会在" + eta + "回复。"
                : "当前为非服务时间，我们会在" + eta + "回复。";
        return "已记录你的问题（工单号 " + ticketId + "）。" + when + "你可以用工单号随时查询进度。";
    }

    private String reuseMessage(String ticketId) {
        return "你之前反馈的问题已记录（工单号 " + ticketId + "），无需重复提交。你可以用工单号随时查询进度。";
    }

    String etaText(Instant at) {
        AiProperties.Handoff h = properties.getHandoff();
        return inServiceHours(at) ? Math.max(1, h.getEtaHours()) + " 小时内" : h.getOfflineReply();
    }

    private boolean inServiceHours(Instant at) {
        AiProperties.Handoff h = properties.getHandoff();
        int hour = at.atZone(clock.getZone()).getHour();
        return hour >= h.getServiceStartHour() && hour < h.getServiceEndHour();
    }

    private String notify(HandoffTicket ticket) {
        String url = properties.getHandoff().getNotifyWebhookUrl();
        if (url == null || url.isBlank()) {
            return NOTIFY_SKIPPED;
        }
        int timeoutMs = Math.max(100, properties.getHandoff().getNotifyTimeoutMs());
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("msgtype", "text");
            Object request = ticket.getContextDigest() == null ? "" : ticket.getContextDigest().get("user_request");
            String content = "【AI客服工单】" + ticket.getTicketId()
                    + "\n原因：" + ticket.getReason()
                    + "\n会话：" + ticket.getSessionId()
                    + "\n用户问题：" + truncate(String.valueOf(request), 200)
                    + "\n查询：" + queryUrl(ticket.getTicketId());
            payload.put("text", Map.of("content", content));
            payload.put("ticket_id", ticket.getTicketId());
            payload.put("session_id", ticket.getSessionId());
            payload.put("reason", ticket.getReason());
            String json = objectMapper.writeValueAsString(payload);

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(timeoutMs))
                    .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<Void> resp = client.send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                return NOTIFY_SENT;
            }
            log.warn("[handoff] notify non-2xx, ticketId={}, status={}", ticket.getTicketId(), resp.statusCode());
            return NOTIFY_FAILED;
        } catch (Exception e) {
            // 通知失败不能把用户对话打挂，也不能影响用户拿到工单号
            log.warn("[handoff] notify failed, ticketId={}, error={}", ticket.getTicketId(), e.toString());
            return NOTIFY_FAILED;
        }
    }

    private void append(HandoffTicket ticket) {
        String path = properties.getHandoff().getStorePath();
        if (path == null || path.isBlank()) {
            return;
        }
        try {
            Path file = Path.of(path);
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            String line = objectMapper.writeValueAsString(ticket) + System.lineSeparator();
            synchronized (this) {
                Files.writeString(file, line, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (Exception e) {
            log.warn("[handoff] persist failed, path={}, error={}", path, e.toString());
        }
    }

    private long reuseWindowMillis() {
        return Math.max(0, properties.getHandoff().getReuseWindowMinutes()) * 60_000L;
    }

    private String queryUrl(String ticketId) {
        return "/mall-ai/handoff/" + ticketId;
    }

    private Instant parseInstant(String text) {
        try {
            return text == null ? Instant.now(clock) : Instant.parse(text);
        } catch (Exception e) {
            return Instant.now(clock);
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        String cleaned = s.replace('\n', ' ').trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }
}
