package com.macro.mall.ai.stream;

import com.macro.mall.ai.config.AiProperties;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * SSE 流通道注册表：按 streamId 保留最近一段时间的帧，用于 {@code Last-Event-ID} 断线续传。
 *
 * <p>ID 约定 {@code <streamId>-<seq>}：streamId 区分「哪一次提问的流」，seq 是该流内的帧序号。
 * 不能用「会话内全局序号」——否则用户重连旧请求后再发新问题时，无法区分是续传还是新一轮提问。
 *
 * <p>P1 为单实例进程内缓存（重连须落到同一实例）；多实例部署时换 Redis Stream / pub-sub，接口不变。
 */
@Component
public class SseStreamHub {

    private static final int MAX_CHANNELS = 512;

    private final Map<String, SseChannel> byStreamId = new ConcurrentHashMap<>();
    private final Map<String, SseChannel> latestBySession = new ConcurrentHashMap<>();
    private final AiProperties properties;
    private final Clock clock;

    public SseStreamHub(AiProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** 新一轮提问：开启新通道并替换该会话的「最新通道」。 */
    public SseChannel open(String sessionId) {
        purge();
        String streamId = "s" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        SseChannel channel = new SseChannel(streamId, sessionId,
                properties.getStream().getMaxFrames(), clock::millis);
        byStreamId.put(streamId, channel);
        latestBySession.put(sessionId, channel);
        evictOldestIfNeeded();
        return channel;
    }

    /**
     * 按 {@code Last-Event-ID} 重连：回放缺失帧并在流未结束时继续推送；找不到通道返回 empty。
     */
    public Optional<StreamSubscription> resume(String lastEventId, Consumer<SseFrame> onFrame, Runnable onComplete) {
        purge();
        Optional<Parsed> parsed = parse(lastEventId);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        SseChannel channel = byStreamId.get(parsed.get().streamId());
        if (channel == null) {
            return Optional.empty();
        }
        return Optional.of(channel.subscribe(parsed.get().seq(), onFrame, onComplete));
    }

    /** 测试/排障：查看某个 Last-Event-ID 对应的通道（不存在则 empty）。 */
    public Optional<SseChannel> channelOf(String lastEventId) {
        purge();
        return parse(lastEventId).map(p -> byStreamId.get(p.streamId())).map(c -> c);
    }

    public int channelCount() {
        return byStreamId.size();
    }

    /** 清理超过回放 TTL 的通道（未完成的通道也可能因客户端长期不重连被清理）。 */
    public void purge() {
        long now = clock.millis();
        long ttl = Math.max(1, properties.getStream().getReplayTtlMinutes()) * 60_000L;
        byStreamId.entrySet().removeIf(e -> now - e.getValue().lastActiveAt() > ttl);
        latestBySession.entrySet().removeIf(e -> {
            SseChannel latest = e.getValue();
            SseChannel current = byStreamId.get(latest.streamId());
            return current == null || current != latest;
        });
    }

    private void evictOldestIfNeeded() {
        if (byStreamId.size() <= MAX_CHANNELS) {
            return;
        }
        byStreamId.entrySet().stream()
                .sorted((a, b) -> Long.compare(a.getValue().lastActiveAt(), b.getValue().lastActiveAt()))
                .limit(byStreamId.size() - MAX_CHANNELS)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(byStreamId::remove);
    }

    static Optional<Parsed> parse(String lastEventId) {
        if (lastEventId == null || lastEventId.isBlank()) {
            return Optional.empty();
        }
        String raw = lastEventId.trim();
        int dash = raw.lastIndexOf('-');
        if (dash <= 0 || dash == raw.length() - 1) {
            return Optional.empty();
        }
        try {
            long seq = Long.parseLong(raw.substring(dash + 1));
            if (seq < 0) {
                return Optional.empty();
            }
            return Optional.of(new Parsed(raw.substring(0, dash), seq));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    record Parsed(String streamId, long seq) {
    }
}
