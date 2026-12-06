package com.macro.mall.ai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * AI 客服单服务入口。
 *
 * <p>定位见 docs/ai-customer-service-proposal.md：BFF 与 Agent 编排在同一进程内，
 * 因此会员身份只需在本进程解析一次，不存在跨服务传递身份被伪造的问题。
 */
@EnableFeignClients
@EnableDiscoveryClient
@SpringBootApplication(scanBasePackages = "com.macro.mall")
public class MallAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(MallAiApplication.class, args);
    }

}
