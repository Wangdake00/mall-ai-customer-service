package com.macro.mall.ai.stream;

/** 一条已记录的 SSE 帧：id 为可回放的 opaque 字符串（{@code <streamId>-<seq>}）。 */
public record SseFrame(String id, String event, Object data, long seq, long at) {
}
