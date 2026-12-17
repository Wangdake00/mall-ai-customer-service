package com.macro.mall.ai.kb;

/**
 * FAQ 知识条目（来源与 {@code mall-ai-agent/data/faq_seed.json} 一致）。
 *
 * <p>{@code source} 保留原始 SQL / 设计文档出处，回答时用于标注引用，便于追溯；
 * 当前语料是演示用种子，上线前需运营确认（手册事实 #1）。
 */
public record FaqDoc(
        String docId,
        String title,
        String content,
        String source,
        boolean verified) {
}
