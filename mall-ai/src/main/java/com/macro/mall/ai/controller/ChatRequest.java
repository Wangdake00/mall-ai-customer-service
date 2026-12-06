package com.macro.mall.ai.controller;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 对话请求。
 *
 * @param message   用户输入
 * @param sessionId 会话标识。匿名也要有；不传则由服务端下发，登录后沿用同一个，
 *                  避免「登录后上下文丢失」
 */
public record ChatRequest(
        @NotBlank(message = "message 不能为空")
        @Size(max = 500, message = "message 不能超过 500 字")
        String message,

        @Size(max = 64, message = "sessionId 过长")
        String sessionId) {
}
