package com.macro.mall.ai.session;

import com.macro.mall.ai.config.AiProperties;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 跨轮会话上下文（T5 遗留补齐，P1 为进程内实现）。
 *
 * <p>设计 5.5 节原定短期存 Redis（30min 滑动 TTL）。本机（及无 Redis 的本地/CI 环境）没有 Redis，
 * 所以 P1 先用进程内 Map 提供同样的语义：<b>30min 滑动过期</b>、按会员隔离、最近 6 轮历史、
 * 上轮卡片 id、累计出卡次数与拒绝标记。多实例共享 / 持久化留 P2 换 Redis 适配器（接口不变）。
 *
 * <p>并发：同一 sessionId 的多次请求通过 {@link ConcurrentHashMap#compute} 串行化创建/绑定；
 * 上下文内部的读写方法都在 {@link SessionContext} 上加锁。
 */
@Service
public class SessionService {

    private final AiProperties properties;
    private final Clock clock;
    private final Map<String, SessionContext> sessions = new ConcurrentHashMap<>();

    public SessionService(AiProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 取或创建会话上下文。
     *
     * <p>隔离规则：
     * <ul>
     *   <li>匿名会话首次带登录态（同一 sessionId）→ 绑定 memberId，保留历史（登录后上下文不丢）；</li>
     *   <li>已绑定会员的会话被匿名为同一 sessionId 访问，或另一个会员访问 → 返回不落盘的临时上下文，
     *       绝不读取他人的历史，也不覆盖原会话。</li>
     * </ul>
     */
    public SessionContext open(String sessionId, Long memberId) {
        long now = clock.millis();
        purgeExpired(now);
        SessionContext ctx = sessions.compute(sessionId, (key, existing) -> {
            if (existing == null || expired(existing, now)) {
                return new SessionContext(sessionId, memberId, true, now);
            }
            Long bound = existing.memberId();
            if (bound == null) {
                if (memberId != null) {
                    existing.bindMemberIfAbsent(memberId);
                }
                existing.touch(now);
                return existing;
            }
            if (bound.equals(memberId)) {
                existing.touch(now);
                return existing;
            }
            // 身份不匹配：返回 null 表示不保存；下面构造 detached 上下文
            return existing;
        });
        Long bound = ctx.memberId();
        if (bound != null && !bound.equals(memberId)) {
            return new SessionContext(sessionId, null, false, now);
        }
        evictIfNeeded(now);
        return ctx;
    }

    /** 一轮结束后落历史与卡片计数（仅对已跟踪会话生效）。 */
    public void finishTurn(SessionContext ctx, String userMessage, String assistantAnswer,
                           String intent, List<Long> emittedCardIds, boolean handoff) {
        if (ctx == null || !ctx.tracked()) {
            return;
        }
        long now = clock.millis();
        ctx.appendTurn(new SessionContext.Turn(
                userMessage == null ? "" : userMessage,
                assistantAnswer == null ? "" : assistantAnswer,
                intent == null ? "" : intent,
                emittedCardIds == null ? List.of() : emittedCardIds,
                handoff,
                now), properties.getSession().getMaxTurns());
        if (emittedCardIds != null && !emittedCardIds.isEmpty()) {
            ctx.recordEmittedCards(emittedCardIds);
        }
    }

    /**
     * 卡片是否允许在本轮下发：用户拒绝后永不再出；单会话累计 ≤3 次；
     * 超过 3 次后只在用户明确问商品时放行（设计 6.10）。
     */
    public boolean cardsAllowed(SessionContext ctx, String message) {
        if (ctx == null) {
            return true;
        }
        if (ctx.cardsRefused()) {
            return false;
        }
        if (ctx.cardCount() < properties.getSession().getMaxSessionCards()) {
            return true;
        }
        return SessionPolicy.isExplicitProductAsk(message);
    }

    /** 当前被跟踪的会话数（测试/观测用）。 */
    public int trackedSessionCount() {
        return sessions.size();
    }

    private boolean expired(SessionContext ctx, long now) {
        long ttl = properties.getSession().getTtlMinutes() * 60_000L;
        return now - ctx.lastAccessAt() > ttl;
    }

    private void purgeExpired(long now) {
        List<String> expiredKeys = new ArrayList<>();
        for (Map.Entry<String, SessionContext> e : sessions.entrySet()) {
            if (expired(e.getValue(), now)) {
                expiredKeys.add(e.getKey());
            }
        }
        expiredKeys.forEach(sessions::remove);
    }

    private void evictIfNeeded(long now) {
        int max = Math.max(1, properties.getSession().getMaxSessions());
        if (sessions.size() <= max) {
            return;
        }
        sessions.entrySet().stream()
                .sorted(Comparator.comparingLong(e -> e.getValue().lastAccessAt()))
                .limit(sessions.size() - max)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(sessions::remove);
        // 仅更新 lastAccess 之外的清理：过期项已由 purgeExpired 处理，此处仅防容量无限增长
        if (sessions.size() > max) {
            purgeExpired(now);
        }
    }

}
