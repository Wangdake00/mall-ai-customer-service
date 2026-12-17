package com.macro.mall.ai.audit;

import com.macro.mall.ai.tools.support.ToolContextHolder;
import com.macro.mall.ai.tools.support.ToolResult;
import org.springframework.ai.chat.model.ToolContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单轮请求的工具执行轨迹收集器（挂在 ToolContext 里，随请求结束丢弃）。
 *
 * <p>用途：① 审计日志（ai_tool_call_log 行）；② 识别「话术声称成功但没有任何工具真正执行」
 * （设计第 9 章第 9 条）——这种幻觉靠幂等/锁拦不住，只能靠实际执行记录判定。
 */
public final class ToolCallCollector {

    public record Call(String toolName, Map<String, Object> args, int resultCode, long costMs, long at) {
    }

    private final List<Call> calls = Collections.synchronizedList(new ArrayList<>());

    public void record(String toolName, Map<String, Object> args, int resultCode, long costMs) {
        calls.add(new Call(toolName,
                args == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(args)),
                resultCode, Math.max(0, costMs), System.currentTimeMillis()));
    }

    public List<Call> snapshot() {
        synchronized (calls) {
            return List.copyOf(calls);
        }
    }

    public int size() {
        return calls.size();
    }

    public boolean anyInvoked() {
        return !calls.isEmpty();
    }

    /** 工具方法统一出口：计时、取收集器、记结果码；工具不抛异常，这里也不抛。 */
    public static void record(ToolContext ctx, String toolName, Map<String, Object> args,
                              ToolResult result, long startNanos) {
        try {
            ToolCallCollector collector = ToolContextHolder.toolCallsOrNull(ctx);
            if (collector == null) {
                return;
            }
            long costMs = (System.nanoTime() - startNanos) / 1_000_000L;
            collector.record(toolName, args, result == null ? -1 : result.code(), costMs);
        } catch (Exception ignored) {
            // 审计失败绝不能影响工具返回给模型
        }
    }

    /** 安全构造审计参数（只放脱敏后的业务参数，不放 token / 身份头）。 */
    public static Map<String, Object> args(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) {
                map.put(String.valueOf(kv[i]), kv[i + 1]);
            }
        }
        return map;
    }
}
