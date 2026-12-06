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
