package com.macro.mall.ai.session;

import com.macro.mall.ai.config.AiProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 跨轮会话的确定性断言：30min 滑动过期、身份隔离、历史裁剪、卡片频控与指代消解。
 */
class SessionServiceTest {

    private final MutableClock clock = new MutableClock();
    private final AiProperties props = new AiProperties();
    private final SessionService service = new SessionService(props, clock);

    @Test
    void sameSessionKeepsHistoryWithinSlidingTtl() {
        SessionContext first = service.open("s1", null);
        service.finishTurn(first, "订单未支付多久自动取消", "120 分钟", "faq", List.of(), false);

        SessionContext second = service.open("s1", null);
        assertEquals("订单未支付多久自动取消", second.lastUserMessage());
        assertTrue(second.historyLines(3, 100).get(0).contains("120 分钟"));

        // 滑动：20 分钟后访问一次，再 20 分钟（共 40 分钟但距上次访问 20 分钟）仍不过期
        clock.advance(Duration.ofMinutes(20));
        SessionContext third = service.open("s1", null);
        assertEquals("订单未支付多久自动取消", third.lastUserMessage());
        clock.advance(Duration.ofMinutes(20));
        assertEquals("订单未支付多久自动取消", service.open("s1", null).lastUserMessage());

        // 超过 30 分钟未访问 → 过期，不再带历史
        clock.advance(Duration.ofMinutes(31));
        SessionContext expired = service.open("s1", null);
        assertNull(expired.lastUserMessage());
        assertTrue(expired.turns().isEmpty());
    }

    @Test
    void anonymousSessionBindsMemberAfterLoginAndKeepsHistory() {
        SessionContext anon = service.open("s-login", null);
        service.finishTurn(anon, "我的订单到哪了", "需要登录后查询", "login_required", List.of(), false);

        SessionContext afterLogin = service.open("s-login", 10001L);
        assertTrue(afterLogin.tracked());
        assertEquals(10001L, afterLogin.memberId());
        assertEquals("我的订单到哪了", afterLogin.lastUserMessage());

        // 之后同会员继续使用，上下文延续
        service.finishTurn(afterLogin, "订单 1001 状态", "已发货", "assistant", List.of(), false);
        SessionContext next = service.open("s-login", 10001L);
        assertEquals(2, next.turns().size());
    }

    @Test
    void boundSessionIsNotLeakedToOtherMemberOrAnonymous() {
        SessionContext owner = service.open("s-priv", 10001L);
        service.finishTurn(owner, "我的订单", "已发货", "assistant", List.of(27L), false);

        SessionContext other = service.open("s-priv", 10002L);
        assertFalse(other.tracked(), "他人会话必须隔离，返回不落盘的临时上下文");
        assertNull(other.memberId());
        assertTrue(other.turns().isEmpty());
        assertTrue(other.lastCardIds().isEmpty());

        SessionContext anon = service.open("s-priv", null);
        assertFalse(anon.tracked(), "会员会话不能被匿名访问读取");
        assertTrue(anon.turns().isEmpty());

        // 原会员上下文不受影响
        SessionContext again = service.open("s-priv", 10001L);
        assertTrue(again.tracked());
        assertEquals("我的订单", again.lastUserMessage());
        assertEquals(List.of(27L), again.lastCardIds());
    }

    @Test
    void historyIsTrimmedToMaxTurns() {
        props.getSession().setMaxTurns(2);
        SessionContext ctx = service.open("s-trim", null);
        service.finishTurn(ctx, "问题1", "答1", "faq", List.of(), false);
        service.finishTurn(ctx, "问题2", "答2", "faq", List.of(), false);
        service.finishTurn(ctx, "问题3", "答3", "faq", List.of(), false);

        assertEquals(2, ctx.turns().size());
        assertEquals("问题3", ctx.lastUserMessage());
        assertEquals(2, ctx.historyLines(10, 50).size());
        // 保留最近 1 轮
        assertEquals(1, ctx.historyLines(1, 50).size());
        assertTrue(ctx.historyLines(1, 50).get(0).contains("问题3"));
    }

    @Test
    void cardFrequencyLimitsProactiveCardsAndHonoursRefusal() {
        SessionContext ctx = service.open("s-card", null);
        assertTrue(service.cardsAllowed(ctx, "你好"));

        service.finishTurn(ctx, "推荐耳机", "答", "assistant", List.of(1L), false);
        assertEquals(1, ctx.cardCount());
        service.finishTurn(ctx, "推荐手机", "答", "assistant", List.of(2L), false);
        service.finishTurn(ctx, "推荐裙子", "答", "assistant", List.of(3L), false);
        assertEquals(3, ctx.cardCount());

        // 超过 3 次：普通消息不再出卡；明确问商品才放行
        assertFalse(service.cardsAllowed(ctx, "你好"));
        assertFalse(service.cardsAllowed(ctx, "那确认收货呢"));
        assertTrue(service.cardsAllowed(ctx, "有没有蓝牙耳机推荐"));
        assertTrue(service.cardsAllowed(ctx, "小米手机有货吗"));

        // 用户拒绝后：即使明确问商品也不再出卡
        ctx.markCardsRefused();
        assertFalse(service.cardsAllowed(ctx, "有没有蓝牙耳机推荐"));
    }

    @Test
    void referenceResolutionUsesOnlyShownCards() {
        assertEquals(2L, SessionPolicy.resolveReference("第二个", List.of(1L, 2L)));
        assertEquals(1L, SessionPolicy.resolveReference("第1款呢", List.of(1L, 2L)));
        assertEquals(2L, SessionPolicy.resolveReference("就它吧", List.of(1L, 2L)));
        assertEquals(1L, SessionPolicy.resolveReference("就它吧", List.of(1L)));
        assertNull(SessionPolicy.resolveReference("第三个", List.of(1L, 2L)));
        assertNull(SessionPolicy.resolveReference("第二个", List.of()));
        assertTrue(SessionPolicy.hasReference("第二个"));
        assertTrue(SessionPolicy.hasReference("就它吧"));
        assertFalse(SessionPolicy.hasReference("你好"));
    }

    @Test
    void refusalPolicyMatchesCommonPhrases() {
        assertTrue(SessionPolicy.isRefusal("别推荐了"));
        assertTrue(SessionPolicy.isRefusal("不要推荐商品"));
        assertTrue(SessionPolicy.isRefusal("别再推了"));
        assertFalse(SessionPolicy.isRefusal("有没有蓝牙耳机推荐"));
        assertFalse(SessionPolicy.isRefusal("帮我查订单"));
    }

    /** 可推进的固定时钟，避免 sleep 与时间抖动。 */
    static final class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-12-17T02:00:00Z");

        void advance(Duration d) {
            instant = instant.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
