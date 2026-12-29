package com.macro.mall.ai.kb;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.config.AiProperties;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * FAQ 检索：中文 bigram BM25（P1，零向量库、零 ES）。
 *
 * <p><b>为什么复刻 Python 的算法而不是引 Lucene</b>：T6 要用 {@code mall-ai-agent/eval}
 * 做双实现交叉验证，只有分词、BM25 公式、归一化与阈值完全一致，两边分数才能逐条对齐。
 * 实现逐行对应 {@code mall-ai-agent/app/retriever.py}。
 *
 * <p><b>为什么要「至少命中一个长度 ≥2 的 bigram」硬门槛</b>：中文按单字切分时，
 * 任意查询都能和 FAQ 共享「的 / 了 / 订单」等单字造成误召回（Python 骨架实测踩过的坑）。
 * 无命中必须返回空列表，由上层 Graph 转人工，绝不把低相关文档喂给模型编造答案。
 *
 * <p><b>P0 评测增强</b>：停用词门禁 + 标题加权（{@code titleBoost}）与 Python 侧一致；
 * 同义词/关键词扩展仅在 Python 离线评测 {@code golden_eval.py} 中实现（{@code use_synonyms}），
 * 用于 Recall@3 前后对比，Java 线上检索的启用留 P1。
 */
@Component
public class FaqRetriever {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final String SEED_RESOURCE = "/kb/faq_seed.json";
    private static final double K1 = 1.5;
    private static final double B = 0.75;
    private static final double NORMALIZER = 3.0;

    /**
     * 停用词（bigram 级）：客服语料里的高频低信息量连接词，不参与「长度>=2 bigram」门禁。
     * 与 Python {@code app/retriever.py} 的 STOPWORDS 完全一致（交叉验证）。
     */
    private static final Set<String> STOPWORDS = Set.of(
            "为准", "说明", "提示", "详情", "使用", "决定", "具体", "页面",
            "当前", "相关", "根据", "包括", "包含", "例如", "需要", "可以",
            "问题", "测试", "怎么", "如何", "什么");

    private final List<FaqDoc> docs;
    private final List<List<String>> docTokens;
    private final List<List<String>> titleTokens;
    private final List<Map<String, Integer>> titleTf;
    private final int[] docLen;
    private final int[] titleLen;
    private final double avgdl;
    private final List<Map<String, Integer>> tf;
    private final Map<String, Integer> df;
    private final double minScore;
    private final int defaultTopK;
    private final double titleBoost;

    public FaqRetriever() {
        this(new AiProperties());
    }

    public FaqRetriever(AiProperties properties) {
        this(loadSeed(), properties.getRetrieval().getMinScore(), properties.getRetrieval().getTopK(), 0.0);
    }

    public FaqRetriever(double minScore, int defaultTopK) {
        this(loadSeed(), minScore, defaultTopK, 0.0);
    }

    public FaqRetriever(double minScore, int defaultTopK, double titleBoost) {
        this(loadSeed(), minScore, defaultTopK, titleBoost);
    }

    /** 测试可注入固定文档集。 */
    public FaqRetriever(List<FaqDoc> docs, double minScore, int defaultTopK) {
        this(docs, minScore, defaultTopK, 0.0);
    }

    /** 测试可注入固定文档集；titleBoost 为标题加权系数（0 关闭）。 */
    public FaqRetriever(List<FaqDoc> docs, double minScore, int defaultTopK, double titleBoost) {
        this.docs = List.copyOf(docs);
        this.minScore = minScore;
        this.defaultTopK = defaultTopK;
        this.titleBoost = titleBoost;
        this.docTokens = new ArrayList<>(this.docs.size());
        this.titleTokens = new ArrayList<>(this.docs.size());
        this.docLen = new int[this.docs.size()];
        this.titleLen = new int[this.docs.size()];
        this.tf = new ArrayList<>(this.docs.size());
        this.titleTf = new ArrayList<>(this.docs.size());
        this.df = new HashMap<>();
        long totalLen = 0;
        for (int i = 0; i < this.docs.size(); i++) {
            FaqDoc d = this.docs.get(i);
            List<String> tokens = tokenize(nullToEmpty(d.title()) + " " + nullToEmpty(d.content()));
            List<String> tTokens = tokenize(nullToEmpty(d.title()));
            docTokens.add(tokens);
            titleTokens.add(tTokens);
            docLen[i] = tokens.size();
            titleLen[i] = tTokens.size();
            totalLen += tokens.size();
            Map<String, Integer> freq = new HashMap<>();
            for (String t : tokens) {
                freq.merge(t, 1, Integer::sum);
            }
            tf.add(freq);
            Map<String, Integer> tFreq = new HashMap<>();
            for (String t : tTokens) {
                tFreq.merge(t, 1, Integer::sum);
            }
            titleTf.add(tFreq);
            for (String t : new HashSet<>(tokens)) {
                df.merge(t, 1, Integer::sum);
            }
        }
        this.avgdl = this.docs.isEmpty() ? 1.0 : (double) totalLen / this.docs.size();
    }

    /**
     * 与 Python {@code tokenize} 逐字符一致：去所有空白 + 小写；每个可用字符输出单字，
     * 相邻两个可用字符再输出一个 bigram。
     */
    public static List<String> tokenize(String text) {
        if (text == null) {
            return List.of();
        }
        String s = WHITESPACE.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
        List<String> tokens = new ArrayList<>(s.length() * 2);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            boolean usable = isUsable(ch);
            if (usable) {
                tokens.add(String.valueOf(ch));
            }
            if (i + 1 < s.length()) {
                char nxt = s.charAt(i + 1);
                if (usable && isUsable(nxt)) {
                    tokens.add("" + ch + nxt);
                }
            }
        }
        return tokens;
    }

    private static boolean isUsable(char ch) {
        if (ch >= '\u4e00' && ch <= '\u9fff') {
            return true;
        }
        // 对齐 Python str.isalnum()：字母与数字（含拉丁、全角数字等）
        return Character.isLetterOrDigit(ch);
    }

    public List<Hit> search(String query) {
        return search(query, defaultTopK);
    }

    public List<Hit> search(String query, int topK) {
        List<String> qTerms = tokenize(query);
        if (qTerms.isEmpty() || docs.isEmpty()) {
            return List.of();
        }
        Set<String> uniqueTerms = new HashSet<>(qTerms);
        Set<String> meaningful = new HashSet<>();
        for (String t : qTerms) {
            if (t.length() >= 2 && !STOPWORDS.contains(t)) {
                meaningful.add(t);
            }
        }
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < docs.size(); i++) {
            if (!meaningful.isEmpty()) {
                boolean anyBigramHit = false;
                for (String t : meaningful) {
                    if (tf.get(i).getOrDefault(t, 0) > 0) {
                        anyBigramHit = true;
                        break;
                    }
                }
                if (!anyBigramHit) {
                    continue;
                }
            }
            int dl = Math.max(docLen[i], 1);
            double score = 0.0;
            for (String term : uniqueTerms) {
                int f = tf.get(i).getOrDefault(term, 0);
                if (f > 0) {
                    double denom = f + K1 * (1 - B + B * dl / avgdl);
                    score += idf(term) * (f * (K1 + 1)) / denom;
                }
                // 标题加权：标题命中的 term 额外加分（titleBoost > 0 时生效）
                if (titleBoost > 0) {
                    int tfTitle = titleTf.get(i).getOrDefault(term, 0);
                    if (tfTitle > 0) {
                        int tdl = Math.max(titleLen[i], 1);
                        double tdenom = tfTitle + K1 * (1 - B + B * tdl / avgdl);
                        score += titleBoost * idf(term) * (tfTitle * (K1 + 1)) / tdenom;
                    }
                }
            }
            double normalized = score > 0 ? score / (score + NORMALIZER) : 0.0;
            if (normalized >= minScore) {
                FaqDoc d = docs.get(i);
                hits.add(new Hit(d.docId(), d.title(), d.content(), d.source(), d.verified(),
                        round4(normalized), round4(score)));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed()
                .thenComparing(Hit::docId));
        return List.copyOf(hits.subList(0, Math.min(Math.max(topK, 0), hits.size())));
    }

    private double idf(String term) {
        int d = df.getOrDefault(term, 0);
        return Math.log(1.0 + (docs.size() - d + 0.5) / (d + 0.5));
    }

    /** 带 doc_id 的引用上下文，生成侧必须据此标注来源（设计 5.4）。 */
    public static String formatContext(List<Hit> hits) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) {
            Hit h = hits.get(i);
            if (i > 0) {
                sb.append('\n');
            }
            sb.append('[').append(h.docId()).append("] ")
                    .append(nullToEmpty(h.title())).append('：')
                    .append(nullToEmpty(h.content())).append("（来源：")
                    .append(nullToEmpty(h.source())).append('）');
        }
        return sb.toString();
    }

    public int size() {
        return docs.size();
    }

    public double minScore() {
        return minScore;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static List<FaqDoc> loadSeed() {
        try (InputStream in = FaqRetriever.class.getResourceAsStream(SEED_RESOURCE)) {
            if (in == null) {
                return List.of();
            }
            ObjectMapper mapper = new ObjectMapper();
            List<Map<String, Object>> raw = mapper.readValue(in, new TypeReference<>() {
            });
            List<FaqDoc> list = new ArrayList<>();
            for (Map<String, Object> item : raw) {
                Object content = item.get("content");
                if (content == null || String.valueOf(content).isBlank()) {
                    continue;
                }
                list.add(new FaqDoc(
                        str(item.get("doc_id")),
                        str(item.get("title")),
                        str(content),
                        str(item.get("source")),
                        Boolean.TRUE.equals(item.get("verified"))));
            }
            return Collections.unmodifiableList(list);
        } catch (Exception e) {
            throw new IllegalStateException("加载 FAQ 种子语料失败: " + SEED_RESOURCE, e);
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** 检索命中（score 为压缩到 (0,1) 的归一化分，rawScore 为原始 BM25）。 */
    public record Hit(
            String docId,
            String title,
            String content,
            String source,
            boolean verified,
            double score,
            double rawScore) {
    }
}
