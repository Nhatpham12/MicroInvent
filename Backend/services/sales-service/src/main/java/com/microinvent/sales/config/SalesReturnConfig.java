package com.microinvent.sales.config;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Bảng phí đổi trả + đồng hồ hệ thống (tách bean để test cố định "hôm nay" khi tính số ngày từ lúc xuất). */
@Configuration
@EnableConfigurationProperties(SalesReturnPolicy.class)
public class SalesReturnConfig {

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemDefaultZone();
    }
}
