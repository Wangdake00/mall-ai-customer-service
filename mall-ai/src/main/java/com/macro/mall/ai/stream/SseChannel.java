package com.macro.mall.ai.stream;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 单次流式回答的通道（T5 遗留：断线续传）。
 *
 * <p>关键点：**通道独立于某一个 HTTP 连接记录帧**。前端断开时 graph 仍会跑完，
 * 每一帧先写入通道缓冲，再 fan-out 给当前在线订阅者；重连时带 {@code Last-Event-ID}
 * 只需补发 seq 更大的帧，若仍在进行则继续订阅后续帧。这样断线不会丢回答，也不会重跑模型。
 */
public final class SseChannel {

    private final String streamId;
    private final String sessionId;
    private final int maxFrames;
    private final LongSupplier clock;
    private final List<SseFrame> frames = new ArrayList<>();
    private final List<Subscriber> subscribers = new ArrayList<>();
    private long seq;
    private boolean completed;
    private long lastActiveAt;

    SseChannel(String streamId, String sessionId, int maxFrames, LongSupplier clock) {
        this.streamId = streamId;
        this.sessionId = sessionId;
        this.maxFrames = Math.max(8, maxFrames);
        this.clock = clock;
        this.lastActiveAt = clock.getAsLong();
    }

    public String streamId() {
        return streamId;
    }

    public String sessionId() {
        return sessionId;
    }

    public synchronized boolean isCompleted() {
        return completed;
    }

    public synchronized long lastActiveAt() {
        return lastActiveAt;
    }

    public synchronized int frameCount() {
        return frames.size();
    }

    /** 发布一帧：先记录再通知订阅者（订阅者发送失败不影响记录）。 */
    public synchronized SseFrame publish(String event, Object data) {
        seq++;
        long now = clock.getAsLong();
        SseFrame frame = new SseFrame(streamId + "-" + seq, event, data, seq, now);
        lastActiveAt = now;
        if (frames.size() >= maxFrames) {
            frames.remove(0);
        }
        frames.add(frame);
        for (Subscriber sub : List.copyOf(subscribers)) {
            try {
                sub.onFrame.accept(frame);
            } catch (Exception e) {
                // 客户端已断开：移除该订阅者；通道继续记录
                subscribers.remove(sub);
                sub.closed = true;
            }
        }
        return frame;
    }

    /** 标记流结束：通知所有在线订阅者收尾，之后帧仍保留至 TTL 供重连回放。 */
    public synchronized void complete() {
        if (completed) {
            return;
        }
        completed = true;
        lastActiveAt = clock.getAsLong();
        for (Subscriber sub : List.copyOf(subscribers)) {
            try {
                sub.onComplete.run();
            } catch (Exception ignored) {
                // 客户端已断开，忽略
            }
        }
        subscribers.clear();
    }

    /**
     * 订阅 stream：先同步回放 seq > afterSeq 的帧，未完成则继续接收后续帧；已完成则直接回调收尾。
     */
    public synchronized StreamSubscription subscribe(long afterSeq, Consumer<SseFrame> onFrame, Runnable onComplete) {
        List<SseFrame> replay = new ArrayList<>();
        for (SseFrame f : frames) {
            if (f.seq() > afterSeq) {
                replay.add(f);
            }
        }
        try {
            for (SseFrame f : replay) {
                onFrame.accept(f);
            }
        } catch (Exception e) {
            // 重连客户端也已断开：结束该次订阅，避免悬挂
            try {
                onComplete.run();
            } catch (Exception ignored) {
                // ignore
            }
            return StreamSubscription.NONE;
        }
        if (completed) {
            try {
                onComplete.run();
            } catch (Exception ignored) {
                // ignore
            }
            return StreamSubscription.NONE;
        }
        Subscriber sub = new Subscriber(onFrame, onComplete);
        subscribers.add(sub);
        return () -> {
            synchronized (SseChannel.this) {
                sub.closed = true;
                subscribers.remove(sub);
            }
        };
    }

    public synchronized long lastSeq() {
        return seq;
    }

    private static final class Subscriber {
        final Consumer<SseFrame> onFrame;
        final Runnable onComplete;
        boolean closed;

        Subscriber(Consumer<SseFrame> onFrame, Runnable onComplete) {
            this.onFrame = onFrame;
            this.onComplete = onComplete;
        }
    }
}
