package com.macro.mall.ai.stream;

/** 订阅句柄：客户端断开时调用 {@link #close()} 解除订阅；通道仍继续记录帧供重连续传。 */
@FunctionalInterface
public interface StreamSubscription {

    void close();

    StreamSubscription NONE = () -> {
    };
}
