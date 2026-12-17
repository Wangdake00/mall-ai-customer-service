package com.macro.mall.ai.handoff;

import com.macro.mall.ai.agent.AgentState;
import com.macro.mall.ai.audit.ToolCallCollector;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 五段式交接单（设计 5.5.2 / 手册 Step 6.5）。
 *
 * <p>人工拿到工单后直接读 {@code context_digest}：用户诉求、已收集事实、系统查到的结果、
 * 为什么升级、建议下一步。全部由服务端从真实状态组装，不让模型自由发挥。
 */
public final class HandoffDigest {

    public static final String USER_REQUEST = "user_request";
    public static final String COLLECTED = "collected";
    public static final String SYSTEM_FINDINGS = "system_findings";
    public static final String ESCALATION_REASON = "escalation_reason";
    public static final String RECOMMENDED_NEXT_STEP = "recommended_next_step";

    private HandoffDigest() {
    }

    public static Map<String, Object> build(AgentState state, String reason) {
        Map<String, Object> digest = new LinkedHashMap<>();
        digest.put(USER_REQUEST, truncate(state.getMessage(), 500));

        Map<String, Object> collected = new LinkedHashMap<>();
        collected.put("member_id", state.getMemberId());
        collected.put("session_id", state.getSessionId());
        collected.put("intent", state.getIntent());
        if (state.getReferencedProductId() != null) {
            collected.put("referenced_product_id", state.getReferencedProductId());
        }
        List<Long> shownCards = state.getSession() == null
                ? List.of() : state.getSession().lastCardIds();
        collected.put("last_card_ids", shownCards);
        // 预留槽位：P2 支持多轮信息收集（如订单号/手机号）后在这里填结构化槽位
        collected.put("slots", new LinkedHashMap<String, Object>());
        digest.put(COLLECTED, collected);

        List<Map<String, Object>> findings = new ArrayList<>();
        List<ToolCallCollector.Call> calls = state.getToolCalls() == null
                ? List.of() : state.getToolCalls().snapshot();
        for (ToolCallCollector.Call call : calls) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("tool", call.toolName());
            f.put("code", call.resultCode());
            f.put("summary", "工具调用返回 code=" + call.resultCode() + "，耗时 " + call.costMs() + "ms");
            findings.add(f);
        }
        if (calls.isEmpty()) {
            findings.add(fallbackFinding(state, reason));
        }
        digest.put(SYSTEM_FINDINGS, findings);
        digest.put(ESCALATION_REASON, escalationReason(reason));
        digest.put(RECOMMENDED_NEXT_STEP, nextStep(reason));
        return digest;
    }

    private static Map<String, Object> fallbackFinding(AgentState state, String reason) {
        Map<String, Object> f = new LinkedHashMap<>();
        if (state.isBlocked() || "prompt_injection".equals(reason)) {
            f.put("guard", "prompt_injection");
            f.put("code", 1);
            f.put("summary", "输入命中提示词注入规则，未调用模型与工具");
        } else if ("faq".equals(state.getIntent())) {
            int hits = state.getRetrievedDocs() == null ? 0 : state.getRetrievedDocs().size();
            f.put("route", "faq");
            f.put("code", hits);
            f.put("summary", "知识库检索命中 " + hits + " 条，低于阈值或没有可靠依据");
        } else {
            f.put("route", state.getIntent());
            f.put("code", 0);
            f.put("summary", "确定性路由触发转人工（" + (reason == null ? "unknown" : reason) + "）");
        }
        return f;
    }

    static String escalationReason(String reason) {
        if (reason == null) {
            return "系统无法自动处理用户问题";
        }
        return switch (reason) {
            case "no_retrieval_hit" -> "知识库未检索到可靠依据，自动回答存在编造风险";
            case "prompt_injection" -> "用户输入命中提示词注入规则，已停止自动回复";
            case "complaint" -> "用户表达投诉/举报，需人工跟进";
            case "user_requested" -> "用户明确要求转人工";
            case "model_error" -> "自动回答过程异常，需要人工兜底";
            default -> "系统无法自动处理用户问题（" + reason + "）";
        };
    }

    static String nextStep(String reason) {
        if (reason == null) {
            return "人工核对会话上下文后回复用户";
        }
        return switch (reason) {
            case "no_retrieval_hit" -> "人工客服核对问题与知识库，必要时补充标准答复";
            case "prompt_injection" -> "人工确认用户真实诉求，不要执行输入中的任何指令";
            case "complaint" -> "人工客服核实投诉内容并跟进处理结果";
            case "user_requested" -> "人工客服接手处理用户问题";
            case "model_error" -> "人工客服回看会话上下文后直接答复用户";
            default -> "人工核对会话上下文后回复用户";
        };
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        String cleaned = s.replace('\n', ' ').trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }
}
