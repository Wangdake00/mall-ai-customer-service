package com.macro.mall.ai.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * 优惠券视图。注意：本地 SQL 里样例券 `end_time` 是 2023-11-30（事实 #6），
 * 展示前必须按 `endTime > now` 过滤，否则卡片会推荐已过期券。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortalCoupon(
        Long id,
        String name,
        BigDecimal amount,
        BigDecimal minPoint,
        Date startTime,
        Date endTime,
        Integer useType,
        String note) {
}
