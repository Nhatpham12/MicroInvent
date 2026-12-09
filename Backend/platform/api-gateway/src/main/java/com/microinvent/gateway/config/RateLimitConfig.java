package com.microinvent.gateway.config;

import com.microinvent.gateway.filter.JwtAuthenticationFilter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import reactor.core.publisher.Mono;

@Configuration
public class RateLimitConfig {

    private final ClientIpResolver clientIpResolver;

    public RateLimitConfig(ClientIpResolver clientIpResolver) {
        this.clientIpResolver = clientIpResolver;
    }

    /** Giới hạn theo user đã đăng nhập; request chưa đăng nhập (login...) giới hạn theo IP. */
    @Bean
    @Primary
    public KeyResolver userOrIpKeyResolver() {
        return exchange -> {
            Object userId = exchange.getAttribute(JwtAuthenticationFilter.USER_ID_ATTR);
            if (userId != null) {
                return Mono.just("user:" + userId);
            }
            return Mono.just("ip:" + clientIpResolver.resolve(exchange));
        };
    }

    /** Luôn theo IP – cho các API quên mật khẩu / OTP (route identity-password-recovery). */
    @Bean
    public KeyResolver ipKeyResolver() {
        return exchange -> Mono.just("ip:" + clientIpResolver.resolve(exchange));
    }
}
