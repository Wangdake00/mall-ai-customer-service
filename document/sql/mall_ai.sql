-- =============================================================================
-- mall-ai 模块 DDL（P1 用 JSONL 本地存储，字段与此处保持一致；上线 MySQL 时直接建表）
-- 数据来源：docs/ai-customer-service-implementation.md Step 6.5 与设计 9.x
-- =============================================================================

-- 转人工留言工单（设计 5.5.2 / 手册 Step 6.5）
CREATE TABLE IF NOT EXISTS `ai_handoff_ticket` (
    `id`             bigint       NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    `ticket_id`      varchar(40)  NOT NULL COMMENT '工单号 tk_<32hex>，对用户展示',
    `session_id`     varchar(64)  NOT NULL COMMENT '创建工单时的会话 id（匿名工单归属依据）',
    `member_id`      bigint       DEFAULT NULL COMMENT '会员 id；匿名留言为 NULL',
    `reason`         varchar(40)  NOT NULL COMMENT 'no_retrieval_hit / prompt_injection / complaint / user_requested / model_error',
    `context_digest` json         DEFAULT NULL COMMENT '五段式交接单：user_request / collected / system_findings / escalation_reason / recommended_next_step',
    `status`         varchar(16)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN / CLOSED',
    `notify_status`  varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'SENT / FAILED / SKIPPED',
    `created_at`     datetime(3)  NOT NULL COMMENT '创建时间',
    `closed_at`      datetime(3)  DEFAULT NULL COMMENT '关闭时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ticket_id` (`ticket_id`),
    KEY `idx_session_id` (`session_id`),
    KEY `idx_member_id` (`member_id`),
    KEY `idx_created_at` (`created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'AI 客服转人工留言工单';

-- 工具调用审计（设计第 8/9 章：口头执行检测）
CREATE TABLE IF NOT EXISTS `ai_tool_call_log` (
    `id`              bigint       NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    `call_id`         varchar(40)  NOT NULL COMMENT '调用 id tc_<12hex>',
    `request_id`      varchar(64)  NOT NULL COMMENT '单轮请求 id',
    `session_id`      varchar(64)  DEFAULT NULL COMMENT '会话 id',
    `member_id`       bigint       DEFAULT NULL COMMENT '会员 id；匿名为 NULL',
    `tool_name`       varchar(64)  NOT NULL COMMENT '工具名；未调用任何工具却声称成功时为 (none)',
    `args`            json         DEFAULT NULL COMMENT '入参（脱敏，无 token / 身份头）',
    `result_code`     int          DEFAULT NULL COMMENT '工具结果码',
    `cost_ms`         int          DEFAULT NULL COMMENT '耗时毫秒',
    `invoked`         tinyint(1)   NOT NULL DEFAULT 1 COMMENT '工具是否真实执行',
    `claimed_success` tinyint(1)   NOT NULL DEFAULT 0 COMMENT '回答是否声称成功（已退款/已取消等）',
    `created_at`      datetime(3)  NOT NULL COMMENT '记录时间',
    PRIMARY KEY (`id`),
    KEY `idx_request_id` (`request_id`),
    KEY `idx_session_id` (`session_id`),
    KEY `idx_tool_name` (`tool_name`),
    KEY `idx_created_at` (`created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'AI 客服工具调用审计';
