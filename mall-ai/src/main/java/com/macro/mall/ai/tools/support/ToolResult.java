package com.macro.mall.ai.tools.support;

/**
 * 工具统一返回结构。
 *
 * <p>为什么要自己包一层，而不是直接把 {@code CommonResult} 丢给模型：
 * <ul>
 *   <li>{@code CommonResult} 的 {@code code=200} 只说明 HTTP 链路通，业务失败（如订单不存在）也会是 200；</li>
 *   <li>模型需要的是「成功/失败 + 一句人话 + 结构化数据」，失败时必须能在不抛异常的前提下表达，
 *       否则一次上游 500 就会让整轮对话崩掉。</li>
 * </ul>
 *
 * <p>约定：**工具永不抛异常**，任何失败都翻译成本结构返回，由模型决定怎么跟用户说。
 */
public record ToolResult(int code, String msg, Object data) {

    public static final int OK = 0;
    /** 参数非法（模型传了越界值、缺必填） */
    public static final int INVALID_ARG = 4001;
    /** 目标不存在（订单不存在 / 商品已下架） */
    public static final int NOT_FOUND = 4004;
    /** 需要登录才能继续（不是 401，前端据此弹登录） */
    public static final int LOGIN_REQUIRED = 4010;
    /** 越权访问（订单不属于当前会员） */
    public static final int FORBIDDEN = 4030;
    /** 上游不可用 / 超时 */
    public static final int UPSTREAM_ERROR = 5001;

    public static ToolResult ok(Object data) {
        return new ToolResult(OK, "success", data);
    }

    public static ToolResult fail(int code, String msg) {
        return new ToolResult(code, msg, null);
    }

    public static ToolResult loginRequired() {
        return fail(LOGIN_REQUIRED, "该问题需要登录后才能查询，请提示用户先登录。");
    }

    public static ToolResult invalidArg(String msg) {
        return fail(INVALID_ARG, msg);
    }

    public static ToolResult notFound(String msg) {
        return fail(NOT_FOUND, msg);
    }

    public static ToolResult upstreamError() {
        return fail(UPSTREAM_ERROR, "暂时无法查询，请稍后再试。");
    }

    public boolean isOk() {
        return code == OK;
    }

}
