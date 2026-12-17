package com.macro.mall.ai.stream;

import com.macro.mall.ai.config.AiProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SSE 断线续传确定性断言：帧带 id、重连只补缺失帧、进行中的流继续收、TTL 过期返回空。
 */
class SseStreamHubTest {

    private final MutableClock clock = new MutableClock();
    private final AiProperties props = new AiProperties();
    private final SseStreamHub hub = new SseStreamHub(props, clock);

    @Test
    void publishedFramesCarryIncrementingIds() {
        SseChannel channel = hub.open("s1");
        SseFrame f1 = channel.publish("message_delta", Map.of("delta", "你"));
        SseFrame f2 = channel.publish("message", Map.of("answer", "你好"));

        assertEquals(channel.streamId() + "-1", f1.id());
        assertEquals(channel.streamId() + "-2", f2.id());
        assertEquals(1, f1.seq());
        assertEquals(2, f2.seq());
    }

    @Test
    void resumeReplaysOnlyFramesAfterLastEventIdForCompletedStream() {
        SseChannel channel = hub.open("s1");
        SseFrame f1 = channel.publish("message_delta", Map.of("delta", "a"));
        SseFrame f2 = channel.publish("message_delta", Map.of("delta", "b"));
        SseFrame f3 = channel.publish("message", Map.of("answer", "ab"));
        channel.complete();

        List<SseFrame> replayed = new ArrayList<>();
        AtomicInteger completed = new AtomicInteger();
        Optional<StreamSubscription> sub = hub.resume(f1.id(), replayed::add, completed::incrementAndGet);

        assertTrue(sub.isPresent());
        assertEquals(List.of(f2.id(), f3.id()), replayed.stream().map(SseFrame::id).toList());
        assertEquals(1, completed.get(), "已完成的流重连应回放缺失帧后直接收尾");
    }

    @Test
    void reconnectDuringLiveStreamGetsBufferedFramesAndFutureFrames() {
        SseChannel channel = hub.open("s1");
        SseFrame f1 = channel.publish("message_delta", Map.of("delta", "1"));
        SseFrame f2 = channel.publish("message_delta", Map.of("delta", "2"));

        List<SseFrame> received = new ArrayList<>();
        AtomicInteger completed = new AtomicInteger();
        StreamSubscription sub = hub.resume(f1.id(), received::add, completed::incrementAndGet).orElseThrow();
        assertEquals(List.of(f2.id()), received.stream().map(SseFrame::id).toList());

        SseFrame f3 = channel.publish("done", Map.of("reason", "ok"));
        assertEquals(List.of(f2.id(), f3.id()), received.stream().map(SseFrame::id).toList());
        assertEquals(0, completed.get());

        channel.complete();
        assertEquals(1, completed.get());
        sub.close();
    }

    @Test
    void closedSubscriptionStopsReceivingFramesButChannelKeepsRecording() {
        SseChannel channel = hub.open("s1");
        SseFrame f1 = channel.publish("message_delta", Map.of("delta", "1"));
        List<SseFrame> received = new ArrayList<>();
        StreamSubscription sub = hub.resume(f1.id(), received::add, () -> {
        }).orElseThrow();
        sub.close();
        channel.publish("message", Map.of("answer", "1"));
        assertTrue(received.isEmpty());
        assertEquals(2, channel.frameCount(), "订阅断开后通道仍记录帧，供重连补发");
    }

    @Test
    void unknownOrMalformedLastEventIdReturnsEmpty() {
        assertTrue(hub.resume("", f -> {
        }, () -> {
        }).isEmpty());
        assertTrue(hub.resume("not-a-valid-id", f -> {
        }, () -> {
        }).isEmpty());
        assertTrue(hub.resume("sdeadbeef-1", f -> {
        }, () -> {
        }).isEmpty());
    }

    @Test
    void expiredStreamIsPurgedAndResumeFails() {
        SseChannel channel = hub.open("s1");
        SseFrame f1 = channel.publish("done", Map.of("reason", "ok"));
        channel.complete();
        assertTrue(hub.channelOf(f1.id()).isPresent());

        clock.advance(Duration.ofMinutes(props.getStream().getReplayTtlMinutes() + 1));
        assertTrue(hub.resume(f1.id(), f -> {
        }, () -> {
        }).isEmpty());
        assertEquals(0, hub.channelCount());
    }

    @Test
    void newTurnReplacesLatestChannelForSession() {
        SseChannel first = hub.open("s1");
        SseFrame f1 = first.publish("done", Map.of("reason", "ok"));
        first.complete();

        clock.advance(Duration.ofSeconds(5));
        SseChannel second = hub.open("s1");
        assertFalse(first.streamId().equals(second.streamId()));
        // 旧流在 TTL 内仍可按自己的 Last-Event-ID 续传
        assertTrue(hub.channelOf(f1.id()).isPresent());
    }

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
