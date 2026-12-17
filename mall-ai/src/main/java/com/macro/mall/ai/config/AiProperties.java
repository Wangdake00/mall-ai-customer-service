package com.macro.mall.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AI 客服业务配置。
 *
 * <p>只放「P1 真的会读到」的键，不要提前铺一堆没代码消费的配置——空配置会让人误以为
 * 功能已实现。后续 T5 接 Graph 时再补 graph/retrieval 段，T7 补 handoff 段。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    private Model model = new Model();

    private Guide guide = new Guide();

    private Compliance compliance = new Compliance();

    private Retrieval retrieval = new Retrieval();

    private Session session = new Session();

    private Stream stream = new Stream();

    private Handoff handoff = new Handoff();

    private Audit audit = new Audit();

    @Data
    public static class Audit {

        /** 工具调用审计 JSONL（字段对齐 ai_tool_call_log DDL）；空串关闭写入 */
        private String logPath = "./data/ai_tool_call_log.jsonl";
    }

    @Data
    public static class Session {

        /** 会话 30 分钟滑动过期（设计 5.5 节短期缓存；P1 进程内实现） */
        private int ttlMinutes = 30;

        /** 保留最近轮数，超出裁剪（token 窗口保护） */
        private int maxTurns = 6;

        /** 进程内最多保留的会话数，超出淘汰最久未活跃的，防内存打满 */
        private int maxSessions = 10000;

        /** 单会话累计主动出卡上限（设计 6.10：≤3 次，超出后仅明确问商品才出卡） */
        private int maxSessionCards = 3;
    }

    @Data
    public static class Stream {

        /** SSE 帧回放 TTL：断线后多久内带 Last-Event-ID 重连仍能续传 */
        private int replayTtlMinutes = 10;

        /** 单个流最多缓存的帧数，超出丢最旧帧（仅用于极端长回答的内存保护） */
        private int maxFrames = 512;
    }

    @Data
    public static class Handoff {

        /** 人工服务时间起（24 小时制整点，含）- 用于 eta 文案 */
        private int serviceStartHour = 9;

        /** 人工服务时间止（24 小时制整点，不含） */
        private int serviceEndHour = 21;

        /** 服务时间内承诺回复时长（小时） */
        private int etaHours = 2;

        /** 非服务时间的回复承诺文案 */
        private String offlineReply = "下一个工作日 12:00 前";

        /** 企业微信/通用 webhook 通知地址；空表示未配置（notify_status=SKIPPED，不假装通知成功） */
        private String notifyWebhookUrl = "";

        /** webhook 超时（毫秒）；通知失败只记状态，不影响用户拿到 ticket_id */
        private int notifyTimeoutMs = 2000;

        /** 工单本地持久化文件（JSONL，追加写）；相对路径基于进程工作目录 */
        private String storePath = "./data/handoff-tickets.jsonl";

        /** 同一会话主动转人工复用已有工单的窗口（分钟），防止连续两轮无命中重复建单 */
        private int reuseWindowMinutes = 30;
    }

    @Data
    public static class Retrieval {

        /**
         * BM25 归一化分阈值（与 Python AI_MIN_RETRIEVAL_SCORE 默认 0.35 一致）。
         * 低于阈值视为无命中，转人工，不把低相关文档喂给模型。
         */
        private double minScore = 0.35;

        /** 检索返回的候选文档数（设计 5.4：Top5） */
        private int topK = 5;
    }

    @Data
    public static class Model {

        /**
         * 是否真的调用大模型。false 时 /chat 返回占位答案，用于无 key 的本地联调与 CI。
         */
        private boolean enabled = false;

        /**
         * 模型名，仅用于响应里回显，实际调用走 spring.ai.dashscope.chat.options.model。
         */
        private String name = "qwen-plus";
    }

    @Data
    public static class Guide {

        /**
         * 单轮最多推送几张商品卡片。P1 固定 1 张（设计 6.10），P2 再放开。
         */
        private int maxCards = 1;
    }

    @Data
    public static class Compliance {

        /**
         * AI 生成内容标识（2025-09-01《人工智能生成合成内容标识办法》已施行）。
         * 固定文案，由服务端拼接，禁止交给模型生成。
         */
        private String aiDisclosure = "内容由 AI 生成，仅供参考";
    }

}
