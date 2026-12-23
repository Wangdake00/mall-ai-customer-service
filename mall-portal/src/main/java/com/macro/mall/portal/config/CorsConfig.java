package com.macro.mall.portal.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 前后端分离部署时的跨域配置。
 * <p>
 * H5 端（如 http://localhost:5173）直连 mall-portal 时会携带 {@code Authorization}、
 * {@code source-client} 等自定义请求头，浏览器会先发 OPTIONS 预检请求；
 * 未配置 CORS 时 Spring MVC 会直接返回 403 Invalid CORS request。
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("Authorization")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
