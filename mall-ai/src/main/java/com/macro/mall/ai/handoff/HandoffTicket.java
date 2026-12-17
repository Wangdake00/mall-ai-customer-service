package com.macro.mall.ai.handoff;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.Map;

/**
 * 转人工留言工单（字段对齐 {@code ai_handoff_ticket} DDL，见 {@code document/sql/mall_ai.sql}）。
 *
 * <p>P1 无 MySQL 依赖：工单以 JSONL 追加写入 {@code ai.handoff.store-path}，启动时回读；
 * JSON 字段名与 DDL 下划线命名保持一致，后续换 JDBC 入库不需要改契约。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class HandoffTicket {

    @JsonProperty("ticket_id")
    private String ticketId;

    @JsonProperty("session_id")
    private String sessionId;

    /** 匿名用户也可留言，因此可空 */
    @JsonProperty("member_id")
    private Long memberId;

    @JsonProperty("reason")
    private String reason;

    /** 五段式交接单：user_request / collected / system_findings / escalation_reason / recommended_next_step */
    @JsonProperty("context_digest")
    private Map<String, Object> contextDigest;

    /** OPEN / CLOSED */
    @JsonProperty("status")
    private String status;

    /** SENT / FAILED / SKIPPED（未配置通知渠道） */
    @JsonProperty("notify_status")
    private String notifyStatus;

    /** ISO-8601 Instant */
    @JsonProperty("created_at")
    private String createdAt;

    /** ISO-8601 Instant，未关闭为 null */
    @JsonProperty("closed_at")
    private String closedAt;
}
