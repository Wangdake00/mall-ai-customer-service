package com.macro.mall.ai.agent;

/** 事件出口（SSE 或 JSON 收集器）。 */
public interface AiEventSink {

    /**
     * @param event 事件名：message / message_delta / product_card / handoff / login_required / done / error
     * @param data  事件负载（会被序列化为 JSON）
     */
    void emit(String event, Object data);

    /**
     * 是否支持增量文本事件（SSE 为 true；JSON 一次性接口为 false，不推 message_delta）。
     */
    default boolean streaming() {
        return false;
    }

    /** 空实现：JSON 接口与单测使用。必须是具名类，Lambda 无法被 Graph 的状态拷贝反序列化。 */
    AiEventSink NOOP = new Noop();

    /** 具名空实现（供 Graph 状态拷贝使用）。 */
    class Noop implements AiEventSink {
        public Noop() {
        }

        @Override
        public void emit(String event, Object data) {
        }
    }
}
