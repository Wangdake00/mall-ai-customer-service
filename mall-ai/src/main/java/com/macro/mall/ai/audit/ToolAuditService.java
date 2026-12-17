package com.macro.mall.ai.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.macro.mall.ai.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 工具调用审计（设计第 8/9 章 ai_tool_call_log）。
 *
 * <p>P1 无 MySQL 依赖：审计以 JSONL 追加写入本地文件（默认 {@code ./data/ai_tool_call_log.jsonl}），
 * 字段与 DDL 对齐，后续可替换为 JDBC 入库。记录内容：
 * <ul>
 *   <li>每次真实工具执行：tool_name / args(脱敏，无 token) / result_code / cost_ms / invoked=true；</li>
 *   <li>话术声称成功：claimed_success=true；若未发生任何工具调用，额外写一条 invoked=false 的告警行
 *       （tool_name="(none)"）——这是识别「模型口头执行」的关键证据。</li>
 * </ul>
 */
@Slf4j
@Service
public class ToolAuditService {

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ToolAuditService(AiProperties properties, ObjectMapper objectMapper, Clock clock) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * 记录一轮对话的工具调用与「口头成功」检测。
     *
     * @return 本轮实际写入审计的记录数（测试用）
     */
    public int recordTurn(String requestId, String sessionId, Long memberId,
                          String answer, ToolCallCollector collector) {
        boolean claimed = SuccessClaims.claimsSuccess(answer);
        List<ToolCallCollector.Call> calls = collector == null ? List.of() : collector.snapshot();
        List<Map<String, Object>> rows = new ArrayList<>();
        String now = Instant.now(clock).toString();

        for (ToolCallCollector.Call call : calls) {
            Map<String, Object> row = baseRow(requestId, sessionId, memberId, now);
            row.put("call_id", "tc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
            row.put("tool_name", call.toolName());
            row.put("args", call.args());
            row.put("result_code", call.resultCode());
            row.put("cost_ms", call.costMs());
            row.put("invoked", true);
            row.put("claimed_success", claimed);
            rows.add(row);
        }
        if (claimed && calls.isEmpty()) {
            Map<String, Object> row = baseRow(requestId, sessionId, memberId, now);
            row.put("call_id", "tc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
            row.put("tool_name", "(none)");
            row.put("args", Map.of());
            row.put("result_code", null);
            row.put("cost_ms", 0);
            row.put("invoked", false);
            row.put("claimed_success", true);
            rows.add(row);
            log.warn("[tool-audit] claimed_success_without_tool requestId={}, sessionId={}, answer={}",
                    requestId, sessionId, truncate(answer, 120));
        }
        for (Map<String, Object> row : rows) {
            append(row);
        }
        return rows.size();
    }

    private Map<String, Object> baseRow(String requestId, String sessionId, Long memberId, String now) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("request_id", requestId);
        row.put("session_id", sessionId);
        row.put("member_id", memberId);
        row.put("created_at", now);
        return row;
    }

    private void append(Map<String, Object> row) {
        String path = properties.getAudit().getLogPath();
        if (path == null || path.isBlank()) {
            return;
        }
        try {
            Path file = Path.of(path);
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            String line = objectMapper.writeValueAsString(row) + System.lineSeparator();
            synchronized (this) {
                Files.writeString(file, line, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (Exception e) {
            // 审计写失败不能把用户对话打挂
            log.warn("[tool-audit] append failed, path={}, error={}", path, e.toString());
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
