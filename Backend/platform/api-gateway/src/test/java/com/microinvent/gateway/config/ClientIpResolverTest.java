package com.microinvent.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class ClientIpResolverTest {

    private static final String TRUSTED = "127\\.0\\.0\\.1|10\\..*|172\\.(1[6-9]|2[0-9]|3[01])\\..*|192\\.168\\..*";
    private final ClientIpResolver resolver = new ClientIpResolver(TRUSTED);

    private static MockServerWebExchange request(String remoteIp, String... xff) {
        MockServerHttpRequest.BaseBuilder<?> b = MockServerHttpRequest.get("/api/v1/auth/forgot-password")
                .remoteAddress(new InetSocketAddress(remoteIp, 40000));
        if (xff.length > 0) {
            b.header("X-Forwarded-For", xff);
        }
        return MockServerWebExchange.from(b);
    }

    @Test
    void behindTrustedProxyUsesClientIpFromXForwardedFor() {
        // Caddy trong mạng Docker 172.19.0.8 gửi IP client thật → mỗi client một bucket
        assertThat(resolver.resolve(request("172.19.0.8", "203.0.113.7"))).isEqualTo("203.0.113.7");
        assertThat(resolver.resolve(request("172.19.0.8", "198.51.100.2"))).isEqualTo("198.51.100.2");
    }

    @Test
    void behindTrustedProxyOnlyTrustsLastHop() {
        // Client tự gửi "1.1.1.1", proxy nối IP thật vào cuối → chỉ tin giá trị cuối
        assertThat(resolver.resolve(request("172.19.0.8", "1.1.1.1, 203.0.113.7"))).isEqualTo("203.0.113.7");
    }

    @Test
    void untrustedRemoteIgnoresXForwardedFor() {
        // Gọi thẳng gateway từ ngoài, tự gửi X-Forwarded-For để né giới hạn → vẫn tính theo remote address
        assertThat(resolver.resolve(request("203.0.113.9", "1.1.1.1"))).isEqualTo("203.0.113.9");
    }

    @Test
    void trustedProxyWithoutHeaderFallsBackToRemoteAddress() {
        assertThat(resolver.resolve(request("172.19.0.8"))).isEqualTo("172.19.0.8");
    }

    @Test
    void noTrustedProxiesConfiguredAlwaysUsesRemoteAddress() {
        ClientIpResolver none = new ClientIpResolver("");
        assertThat(none.resolve(request("172.19.0.8", "203.0.113.7"))).isEqualTo("172.19.0.8");
    }
}
