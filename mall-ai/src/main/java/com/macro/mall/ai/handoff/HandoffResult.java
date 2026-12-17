package com.macro.mall.ai.handoff;

/**
 * 工单创建结果（供 RespondNode 拼 handoff 事件）。
 *
 * @param ticketId     工单号，形如 {@code tk_<32hex>}
 * @param eta          回复时效文案（服务时间内 "2 小时内"，非服务时间 "下一个工作日 12:00 前"）
 * @param queryUrl     查询地址 {@code /mall-ai/handoff/<ticketId>}
 * @param message      bot-only 话术（含工单号，不出现"正在为您转接人工"）
 * @param reused       主动转人工在复用窗口内是否复用了上一张工单
 * @param notifyStatus 通知状态 SENT / FAILED / SKIPPED
 */
public record HandoffResult(String ticketId, String eta, String queryUrl, String message,
                            boolean reused, String notifyStatus) {
}
