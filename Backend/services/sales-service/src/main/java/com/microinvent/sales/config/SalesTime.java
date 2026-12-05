package com.microinvent.sales.config;

import java.time.ZoneId;

/** Múi giờ nghiệp vụ: DATETIME trong DB (paid_at, export_date...) là giờ Việt Nam, không phải UTC. */
public final class SalesTime {

    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private SalesTime() {
    }
}
