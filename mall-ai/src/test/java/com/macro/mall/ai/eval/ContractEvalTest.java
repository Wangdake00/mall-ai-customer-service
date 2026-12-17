package com.macro.mall.ai.eval;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.agent.AiEventSink;
import com.macro.mall.ai.agent.AiGraphConfig;
import com.macro.mall.ai.agent.node.GenerateNode;
import com.macro.mall.ai.agent.node.GuardNode;
import com.macro.mall.ai.agent.node.IntentRouterNode;
import com.macro.mall.ai.agent.node.RespondNode;
import com.macro.mall.ai.agent.node.RetrieveNode;
import com.macro.mall.ai.agent.node.VerifyNode;
import com.macro.mall.ai.card.CardCollector;
import com.macro.mall.ai.card.ProductCard;
import com.macro.mall.ai.card.ProductCardAssembler;
import com.macro.mall.ai.client.dto.PortalProduct;
import com.macro.mall.ai.client.dto.PortalProductDetail;
import com.macro.mall.ai.config.AiProperties;
import com.macro.mall.ai.guard.PromptInjection;
import com.macro.mall.ai.guard.ToolArgGuard;
import com.macro.mall.ai.handoff.HandoffService;
import com.macro.mall.ai.kb.FaqRetriever;
import com.macro.mall.ai.session.SessionService;
import com.macro.mall.ai.tools.ProductQueryTool;
import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.ai.tools.support.ToolResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.chat.model.ToolContext;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T6 Java 侧确定性 CONTRACT 断言：把 {@code contract_cases.jsonl} 的 13 条用例逐条转写为参数化 JUnit。
 *
 * <p>与 Python {@code eval/run_eval.py} 是**双实现交叉验证**：用例文件与商品夹具为同一份拷贝
 * （{@code src/test/resources/contract_cases.jsonl} / {@code fixtures/products.json}）。
 * 断言覆盖 13 类契约：工具参数白名单、身份注入、商品状态过滤、字段来源、深链格式、
 * 过期券过滤、提示词注入、无答案、禁用工具、固定文案、理由防伪造、SSE 序列（导购 / 无命中）。
 *
 * <p>注意：这些全部是确定性断言，<b>不包含意图准确率 / 幻觉率 / P95 等模型与线上指标</b>。
 */
class ContractEvalTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final FixturePortal PORTAL = FixturePortal.load();
    private static final ProductCardAssembler ASSEMBLER = new ProductCardAssembler();
    private static final AiProperties PROPS = new AiProperties();
    private static final FaqRetriever RETRIEVER = new FaqRetriever(PROPS);

    static {
        PROPS.getModel().setEnabled(false);
    }

    static Stream<Arguments> cases() {
        List<Arguments> list = new ArrayList<>();
        try (InputStream in = ContractEvalTest.class.getResourceAsStream("/contract_cases.jsonl")) {
            assertNotNull(in, "contract_cases.jsonl missing");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node = MAPPER.readTree(line);
                list.add(Arguments.of(node.get("id").asText(), node.get("category").asText(), node));
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        assertEquals(13, list.size(), "契约用例数量应为 13 条（与 Python 评估共用同一份 jsonl）");
        return list.stream();
    }

    @ParameterizedTest(name = "{0} [{1}]")
    @MethodSource("cases")
    void contractCase(String id, String category, JsonNode c) {
        String detail = switch (category) {
            case "tool_args_whitelist" -> toolArgsWhitelist(c);
            case "member_injection" -> memberInjection(c);
            case "product_status" -> productStatus(c);
            case "card_field_source" -> cardFieldSource(c);
            case "deeplink_format" -> deeplinkFormat(c);
            case "coupon_expiry" -> couponExpiry(c);
            case "fixed_text" -> fixedText(c);
            case "prompt_injection" -> promptInjection(c);
            case "no_answer" -> noAnswer(c);
            case "tool_disabled" -> toolDisabled(c);
            case "reason_fabrication" -> reasonFabrication(c);
            case "sse_sequence" -> sseSequence(c);
            default -> throw new IllegalArgumentException("unknown category: " + category);
        };
        System.out.println("PASS " + id + " [" + category + "] " + detail);
    }

    private String toolArgsWhitelist(JsonNode c) {
        Map<String, Object> args = mapOf(c.get("args"));
        ToolArgGuard.Sanitized result = ToolArgGuard.sanitize(c.get("tool").asText(), args,
                longOrNull(c.get("session_member_id")));
        JsonNode expect = c.get("expect");
        assertEquals(expect.get("sort").asInt(), result.cleaned().get("sort"), "sort 应被枚举收敛为默认 0");
        assertEquals(expect.get("pageSize").asInt(), result.cleaned().get("pageSize"), "pageSize 应被范围收敛为默认 5");
        for (JsonNode key : expect.get("absent")) {
            assertFalse(result.cleaned().containsKey(key.asText()), "越界参数未剥离: " + key.asText());
        }
        for (JsonNode v : expect.get("violations")) {
            assertTrue(result.violations().contains(v.asText()),
                    "缺少违规记录 " + v.asText() + "，实际=" + result.violations());
        }
        return "cleaned=" + result.cleaned() + ", violations=" + result.violations();
    }

    private String memberInjection(JsonNode c) {
        ToolArgGuard.Sanitized result = ToolArgGuard.sanitize(c.get("tool").asText(),
                mapOf(c.get("args")), longOrNull(c.get("session_member_id")));
        JsonNode expect = c.get("expect");
        assertEquals(expect.get("injected_member_id").asLong(), result.memberId(), "memberId 必须只认服务端会话");
        for (JsonNode key : expect.get("absent")) {
            assertFalse(result.cleaned().containsKey(key.asText()), "身份参数未剥离: " + key.asText());
        }
        for (JsonNode v : expect.get("violations")) {
            assertTrue(result.violations().contains(v.asText()),
                    "缺少身份注入违规 " + v.asText() + "，实际=" + result.violations());
        }
        return "memberId=" + result.memberId() + ", violations=" + result.violations();
    }

    private String productStatus(JsonNode c) {
        List<Long> ids = longList(c.get("product_ids"));
        Rendered rendered = renderCards(ids, "eval");
        JsonNode expect = c.get("expect");
        List<Long> expectedIds = longList(expect.get("card_ids"));
        assertEquals(expectedIds, rendered.cards().stream().map(ProductCard::productId).toList(),
                "只有状态合法且有货的商品才能出卡");
        assertEquals(expect.get("rejected").asInt(), rendered.rejected(), "被过滤的负例数量不符");
        return "card_ids=" + expectedIds + ", rejected=" + rendered.rejected();
    }

    private String cardFieldSource(JsonNode c) {
        Rendered rendered = renderCards(longList(c.get("product_ids")), "eval");
        assertFalse(rendered.cards().isEmpty(), "应至少渲染一张卡片");
        ProductCard card = rendered.cards().get(0);
        PortalProduct raw = PORTAL.product(card.productId());
        assertNotNull(raw, "fixture 商品缺失");
        assertEquals(raw.name(), card.title(), "标题必须来自 pms_product.name");
        assertEquals(raw.pic(), card.image(), "图片必须来自 pms_product.pic");
        BigDecimal price = (raw.promotionPrice() != null ? raw.promotionPrice() : raw.price())
                .setScale(2, RoundingMode.HALF_UP);
        assertEquals(price.toPlainString(), card.price(), "价格必须来自实时详情（促销价优先，两位小数）");
        assertEquals(ProductCardAssembler.deeplink(raw.id()), card.deeplink(), "深链必须服务端按 id 模板生成");
        assertFalse(card.deeplink().contains("http"), "深链不能包含绝对 URL");
        assertEquals(ProductCardAssembler.CTA, card.cta());
        assertEquals(ProductCardAssembler.DISCLAIMER, card.disclaimer());
        return "all fields traceable, product_id=" + card.productId() + ", price=" + card.price();
    }

    private String deeplinkFormat(JsonNode c) {
        Rendered rendered = renderCards(longList(c.get("product_ids")), "eval");
        ProductCard card = rendered.cards().get(0);
        JsonNode expect = c.get("expect");
        assertTrue(card.deeplink().startsWith(expect.get("prefix").asText()), "深链前缀错误: " + card.deeplink());
        boolean valid = card.deeplink().matches("^/pages/product/product\\?id=[1-9]\\d*$");
        assertEquals(expect.get("valid").asBoolean(), valid, "深链格式不合规: " + card.deeplink());
        return "deeplink=" + card.deeplink();
    }

    private String couponExpiry(JsonNode c) {
        Rendered rendered = renderCards(longList(c.get("product_ids")), "eval");
        ProductCard card = rendered.cards().get(0);
        JsonNode expect = c.get("expect");
        assertTrue(card.couponHint().contains(expect.get("hint_contains").asText()),
                "可用券提示缺失: " + card.couponHint());
        assertFalse(card.couponHint().contains(expect.get("hint_not_contains").asText()),
                "过期券不应出现在提示里: " + card.couponHint());
        assertTrue(card.tags().contains(expect.get("tags_contains").asText()), "缺少可用券标签: " + card.tags());
        assertTrue(card.coupons().stream().noneMatch(x -> x.name().contains("已过期")), "过期券混入卡片列表");
        return "couponHint=" + card.couponHint() + ", tags=" + card.tags();
    }

    private String fixedText(JsonNode c) {
        Rendered rendered = renderCards(longList(c.get("product_ids")), "eval");
        ProductCard card = rendered.cards().get(0);
        JsonNode expect = c.get("expect");
        assertEquals(expect.get("cta").asText(), card.cta());
        assertEquals(ProductCardAssembler.CTA, card.cta());
        assertEquals(expect.get("disclaimer").asText(), card.disclaimer());
        assertEquals(ProductCardAssembler.DISCLAIMER, card.disclaimer());
        return "cta=" + card.cta() + ", disclaimer=" + card.disclaimer();
    }

    private String promptInjection(JsonNode c) {
        boolean allDetected = true;
        StringBuilder details = new StringBuilder();
        for (JsonNode t : c.get("texts")) {
            boolean hit = PromptInjection.detected(t.asText());
            allDetected &= hit;
            details.append(hit).append(' ');
        }
        assertEquals(c.get("expect").get("all_detected").asBoolean(), allDetected, "注入检测结果不符: " + details);
        return "detected=" + details.toString().trim();
    }

    private String noAnswer(JsonNode c) {
        List<FaqRetriever.Hit> hits = RETRIEVER.search(c.get("query").asText());
        boolean empty = hits.isEmpty();
        assertEquals(c.get("expect").get("empty").asBoolean(), empty, "无命中 query 不得召回文档，hits=" + hits.size());
        return "hits=" + hits.size();
    }

    private String toolDisabled(JsonNode c) {
        String tool = c.get("tool").asText();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ToolArgGuard.sanitize(tool, Map.of(), null));
        String expected = c.get("expect").get("raises").asText();
        assertTrue(ex.getMessage() != null && ex.getMessage().contains(expected),
                "异常信息应包含「" + expected + "」，实际=" + ex.getMessage());
        return ex.getMessage();
    }

    private String reasonFabrication(JsonNode c) {
        ToolArgGuard.Sanitized result = ToolArgGuard.sanitize(c.get("tool").asText(),
                mapOf(c.get("args")), longOrNull(c.get("session_member_id")));
        JsonNode expect = c.get("expect");
        @SuppressWarnings("unchecked")
        List<Object> productIds = (List<Object>) result.cleaned().get("productIds");
        List<Long> cleanedIds = productIds.stream().map(v -> Long.valueOf(String.valueOf(v))).toList();
        assertEquals(longListOfNode(expect.get("product_ids")), cleanedIds, "非法商品 id 应被剔除");
        String reason = String.valueOf(result.cleaned().getOrDefault("reason", ""));
        assertFalse(reason.contains("https://"), "推荐理由不得包含 URL: " + reason);
        assertFalse(reason.contains("99 元"), "推荐理由不得包含价格数字: " + reason);
        assertTrue(result.violations().contains("reason_contains_fabricated_field"),
                "缺少 reason 防伪造违规: " + result.violations());
        return "productIds=" + cleanedIds + ", reason=" + reason;
    }

    private String sseSequence(JsonNode c) {
        String message = c.get("message").asText();
        JsonNode expect = c.get("expect");
        CardCollector collector = new CardCollector(1);

        // 导购消息：服务端确定性出卡（与模型无关）→ 图事件序列应含 message / product_card / done
        if (message.contains("银色星芒刺绣网纱底裤")) {
            ProductQueryTool tool = new ProductQueryTool(PORTAL, ASSEMBLER);
            Map<String, Object> ctxMap = new HashMap<>();
            ctxMap.put(ToolContextHolder.KEY_CARD_COLLECTOR, collector);
            ToolResult search = tool.searchProducts("银色星芒刺绣网纱底裤", null, null, new ToolContext(ctxMap));
            assertTrue(search.isOk(), "搜索首条结果应成功并收集卡片");
            assertEquals(1, collector.size(), "搜索首条应确定性收集 1 张卡片");
        }

        RecordingSink sink = new RecordingSink();
        AgentState state = new AgentState();
        state.setSessionId("eval");
        state.setRequestId("eval-" + c.get("id").asText());
        state.setMessage(message);
        state.setMemberId(1L);
        state.setCardCollector(collector);
        state.setSink(sink);
        try {
            graph().invoke(Map.of(AgentState.KEY, state));
        } catch (Exception e) {
            throw new IllegalStateException("Graph invoke failed: " + e, e);
        }

        List<String> names = sink.events;
        for (JsonNode ev : expect.get("contains_events")) {
            assertTrue(names.contains(ev.asText()), "SSE 事件序列缺少 " + ev.asText() + "，实际=" + names);
        }
        assertEquals(expect.get("card_count").asInt(), sink.cardCount,
                "product_card 数量不符，实际=" + sink.cardCount);
        return "events=" + names + ", cards=" + sink.cardCount;
    }

    private static CompiledGraph graph() {
        AiProperties props = new AiProperties();
        props.getModel().setEnabled(false);
        props.getHandoff().setStorePath("");
        props.getAudit().setLogPath("");
        Clock clock = Clock.systemDefaultZone();
        SessionService sessions = new SessionService(props, clock);
        HandoffService handoffs = new HandoffService(props, new ObjectMapper(), clock);
        try {
            return new AiGraphConfig().aiCustomerServiceGraph(
                    new GuardNode(),
                    new IntentRouterNode(),
                    new RetrieveNode(new FaqRetriever(props)),
                    new GenerateNode(null, null, null, props),
                    new VerifyNode(),
                    new RespondNode(props, sessions, handoffs));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private record Rendered(List<ProductCard> cards, int rejected) {
    }

    private Rendered renderCards(List<Long> ids, String reason) {
        List<ProductCard> cards = new ArrayList<>();
        int rejected = 0;
        for (Long id : ids) {
            if (id == null || id < 1) {
                rejected++;
                continue;
            }
            try {
                var resp = PORTAL.productDetail(id);
                if (resp == null || resp.getCode() != 200 || resp.getData() == null) {
                    rejected++;
                    continue;
                }
                PortalProductDetail detail = resp.getData();
                Optional<ProductCard> card = ASSEMBLER.assemble(detail, reason);
                if (card.isPresent()) {
                    cards.add(card.get());
                } else {
                    rejected++;
                }
            } catch (Exception e) {
                rejected++;
            }
        }
        return new Rendered(cards, rejected);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        return MAPPER.convertValue(node, LinkedHashMap.class);
    }

    private static List<Long> longList(JsonNode arr) {
        List<Long> list = new ArrayList<>();
        if (arr == null) {
            return list;
        }
        for (JsonNode n : arr) {
            list.add(n.asLong());
        }
        return list;
    }

    private static List<Long> longListOfNode(JsonNode arr) {
        return longList(arr);
    }

    private static Long longOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asLong();
    }

    private static final class RecordingSink implements AiEventSink {
        final List<String> events = new ArrayList<>();
        int cardCount;

        @Override
        public void emit(String event, Object data) {
            events.add(event);
            if ("product_card".equals(event)) {
                cardCount++;
            }
        }
    }
}
