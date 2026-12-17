package com.macro.mall.ai.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 统一时钟来源：会话 TTL、工单服务时间判断、SSE 回放过期都依赖它。
 * 生产用系统时区时钟；单测传固定 Clock 即可复现边界条件，不用 sleep。
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock systemClock() {
        return Clock.systemDefaultZone();
    }
}
