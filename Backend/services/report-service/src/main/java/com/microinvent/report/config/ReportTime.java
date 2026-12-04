package com.microinvent.report.config;

import java.time.ZoneId;

/** Múi giờ nghiệp vụ: ngày báo cáo, DATETIME trong DB là giờ Việt Nam. */
public final class ReportTime {

    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private ReportTime() {
    }
}
