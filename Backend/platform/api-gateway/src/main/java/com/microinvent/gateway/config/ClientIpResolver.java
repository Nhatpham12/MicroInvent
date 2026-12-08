package com.microinvent.gateway.config;

import java.net.InetSocketAddress;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.headers.TrustedProxies;
import org.springframework.cloud.gateway.support.ipresolver.RemoteAddressResolver;
import org.springframework.cloud.gateway.support.ipresolver.XForwardedRemoteAddressResolver;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;

/**
 * IP thật của client cho giới hạn tốc độ.
 * <p>Khi deploy, mọi request tới gateway đi qua Caddy (container "web"), nên remote address luôn là IP của Caddy.
 * Caddy ghi đè X-Forwarded-For bằng IP client (bỏ giá trị client tự gửi), vì vậy:
 * <ul>
 * <li>request đến từ proxy tin cậy ({@code trusted-proxies}) → lấy giá trị cuối của X-Forwarded-For (do proxy ghi,
 * chỉ tin 1 hop);</li>
 * <li>request đến thẳng (không qua proxy tin cậy) → lấy remote address, bỏ qua X-Forwarded-For (không giả mạo được).</li>
 * </ul>
 * Cùng quy tắc với XForwardedHeadersFilter của gateway khi gửi X-Forwarded-For xuống service.
 */
@Component
public class ClientIpResolver {

    private final TrustedProxies trustedProxies;
    private final RemoteAddressResolver forwardedResolver = XForwardedRemoteAddressResolver.maxTrustedIndex(1);

    public ClientIpResolver(@Value("${spring.cloud.gateway.server.webflux.trusted-proxies:}") String trustedProxies) {
        this.trustedProxies = StringUtils.hasText(trustedProxies) ? TrustedProxies.from(trustedProxies) : ip -> false;
    }

    public String resolve(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        if (remote != null && trustedProxies.isTrusted(remote.getHostString())) {
            remote = forwardedResolver.resolve(exchange);
        }
        return Optional.ofNullable(remote).map(InetSocketAddress::getAddress).map(a -> a.getHostAddress())
                .orElse("unknown");
    }
}
