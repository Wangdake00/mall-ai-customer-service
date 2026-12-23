package com.macro.mall.ai.tools.support;

import com.macro.mall.ai.auth.MemberAuth;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 把「当前请求是谁、带没带 token」放进 {@link ToolContextHolder}，请求结束必定清理。
 *
 * <p>清理不是洁癖：Servlet 线程池复用线程，漏清一次，下一个匿名用户就会带着上一个会员的
 * memberId 去查订单。所以 `finally` 里无条件 `clear()`。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ToolContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String authorization = request.getHeader("Authorization");
            // Filter 阶段 RequestContextHolder 尚未绑定，不能用 SaHolder 读取 token，直接解析请求头
            Long memberId = MemberAuth.getMemberIdOrNull(authorization);
            ToolContextHolder.set(new ToolContextHolder.Context(memberId, authorization));
            filterChain.doFilter(request, response);
        } finally {
            ToolContextHolder.clear();
        }
    }

}
