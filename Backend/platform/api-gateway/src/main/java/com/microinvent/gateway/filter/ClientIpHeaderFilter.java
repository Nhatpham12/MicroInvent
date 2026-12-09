package com.microinvent.gateway.filter;

import com.microinvent.gateway.config.ClientIpResolver;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Ghi X-Forwarded-For gửi xuống service = đúng 1 IP client thật (cùng cách tính với giới hạn tốc độ).
 * <p>XForwardedHeadersFilter của gateway (bật {@code trusted-proxies}) chỉ giữ các giá trị X-Forwarded-For là IP
 * proxy tin cậy, nên IP công khai của người dùng (Caddy ghi vào) bị bỏ, service chỉ thấy IP của Caddy
 * (login_histories, audit_logs). Filter này chạy sau cùng và ghi đè header đó.
 * Service lấy giá trị đầu tiên của X-Forwarded-For (hoặc remoteAddr qua forward-headers-strategy) → IP client.
 */
@Component
public class ClientIpHeaderFilter implements HttpHeadersFilter, Ordered {

    static final String X_FORWARDED_FOR = "X-Forwarded-For";

    private final ClientIpResolver clientIpResolver;

    public ClientIpHeaderFilter(ClientIpResolver clientIpResolver) {
        this.clientIpResolver = clientIpResolver;
    }

    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        String ip = clientIpResolver.resolve(exchange);
        if ("unknown".equals(ip)) {
            return input;
        }
        HttpHeaders out = new HttpHeaders();
        out.putAll(input);
        out.set(X_FORWARDED_FOR, ip);
        return out;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
