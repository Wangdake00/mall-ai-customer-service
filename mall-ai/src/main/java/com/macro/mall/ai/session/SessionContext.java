package com.macro.mall.ai.session;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个会话的跨轮上下文（T5 遗留补齐）。
 *
 * <p>保存最近若干轮对话、上轮卡片 id、本会话累计出卡次数、用户是否已拒绝推荐、最近工单等。
 * <b>身份绑定是硬约束</b>：一旦会话绑定到某个会员，匿名或其他会员复用同一 sessionId 时
 * 只能拿到一个不落盘的临时上下文（{@code tracked=false}），绝不读取别人的历史。
 */
public class SessionContext {

    /** 一轮对话（用户问题 + 助手回答 + 本轮元数据）。 */
    public record Turn(String user, String assistant, String intent, List<Long> cardIds,
                       boolean handoff, long at) {
        public Turn {
            cardIds = cardIds == null ? List.of() : List.copyOf(cardIds);
        }
    }

    private final String sessionId;
    private final boolean tracked;
    private Long memberId;
    private final List<Turn> turns = new ArrayList<>();
    private final List<Long> lastCardIds = new ArrayList<>();
    private int cardCount;
    private boolean cardsRefused;
    private String lastTicketId;
    private long lastTicketAt;
    private boolean lastHandoffProactive;
    private long lastAccessAt;

    SessionContext(String sessionId, Long memberId, boolean tracked, long now) {
        this.sessionId = sessionId;
        this.memberId = memberId;
        this.tracked = tracked;
        this.lastAccessAt = now;
    }

    public String sessionId() {
        return sessionId;
    }

    /** 是否属于服务端保存的正式会话；false 表示因身份不匹配而隔离的临时上下文，不落任何状态。 */
    public boolean tracked() {
        return tracked;
    }

    public synchronized Long memberId() {
        return memberId;
    }

    /** 匿名会话首次带登录态访问时绑定会员（登录后沿用同一 sessionId 不丢上下文）。 */
    synchronized boolean bindMemberIfAbsent(Long memberId) {
        if (this.memberId == null) {
            this.memberId = memberId;
            return true;
        }
        return this.memberId.equals(memberId);
    }

    public synchronized long lastAccessAt() {
        return lastAccessAt;
    }

    public synchronized void touch(long now) {
        this.lastAccessAt = now;
    }

    public synchronized List<Turn> turns() {
        return List.copyOf(turns);
    }

    public synchronized void appendTurn(Turn turn, int maxTurns) {
        turns.add(turn);
        while (turns.size() > Math.max(1, maxTurns)) {
            turns.remove(0);
        }
        lastAccessAt = Math.max(lastAccessAt, turn.at());
    }

    /** 最近一条用户问题（用于指代/追问时补全检索）。 */
    public synchronized String lastUserMessage() {
        for (int i = turns.size() - 1; i >= 0; i--) {
            String user = turns.get(i).user();
            if (user != null && !user.isBlank()) {
                return user;
            }
        }
        return null;
    }

    /**
     * 最近对话摘要（供 system prompt 注入），最多取 lastTurns 轮、每轮截断到 maxChars，防止 token 膨胀。
     */
    public synchronized List<String> historyLines(int lastTurns, int maxChars) {
        int from = Math.max(0, turns.size() - Math.max(1, lastTurns));
        List<String> lines = new ArrayList<>();
        for (int i = from; i < turns.size(); i++) {
            Turn t = turns.get(i);
            String user = truncate(t.user(), maxChars);
            String assistant = truncate(t.assistant(), maxChars);
            StringBuilder sb = new StringBuilder();
            if (!user.isBlank()) {
                sb.append("用户: ").append(user);
            }
            if (!assistant.isBlank()) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append("客服: ").append(assistant);
            }
            if (sb.length() > 0) {
                lines.add(sb.toString());
            }
        }
        return lines;
    }

    private static String truncate(String s, int maxChars) {
        if (s == null) {
            return "";
        }
        String cleaned = s.replace('\n', ' ').trim();
        int max = Math.max(1, maxChars);
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }

    public synchronized List<Long> lastCardIds() {
        return List.copyOf(lastCardIds);
    }

    public synchronized int cardCount() {
        return cardCount;
    }

    /** 仅在实际下发卡片后调用，保证被频控过滤的卡不计入次数。 */
    synchronized void recordEmittedCards(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        cardCount += ids.size();
        lastCardIds.clear();
        lastCardIds.addAll(ids);
    }

    public synchronized boolean cardsRefused() {
        return cardsRefused;
    }

    public synchronized void markCardsRefused() {
        this.cardsRefused = true;
    }

    public synchronized String lastTicketId() {
        return lastTicketId;
    }

    public synchronized long lastTicketAt() {
        return lastTicketAt;
    }

    public synchronized boolean lastHandoffProactive() {
        return lastHandoffProactive;
    }

    public synchronized void recordTicket(String ticketId, long at, boolean proactive) {
        this.lastTicketId = ticketId;
        this.lastTicketAt = at;
        this.lastHandoffProactive = proactive;
    }

}
