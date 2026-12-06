package com.macro.mall.ai.tools.support;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;

/**
 * 时间格式化：模型和用户都看不懂 epoch 毫秒，统一转成 {@code yyyy-MM-dd HH:mm}。
 */
public final class TimeText {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private TimeText() {
    }

    public static String of(Date date) {
        if (date == null) {
            return null;
        }
        return FMT.format(date.toInstant().atZone(ZoneId.systemDefault()));
    }

}
