package com.microinvent.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.microinvent.gateway.config.ClientIpResolver;
import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class ClientIpHeaderFilterTest {

    private final ClientIpHeaderFilter filter = new ClientIpHeaderFilter(new ClientIpResolver("172\\.(1[6-9]|2[0-9]|3[01])\\..*"));

    private static MockServerWebExchange exchange(String remoteIp, String xff) {
        return MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/auth/login")
                .remoteAddress(new InetSocketAddress(remoteIp, 40000)).header("X-Forwarded-For", xff));
    }

    @Test
    void publicClientIpBehindCaddyIsSentToService() {
        // Header sau XForwardedHeadersFilter: đã bỏ IP công khai, chỉ còn IP Caddy
        HttpHeaders afterGatewayFilters = new HttpHeaders();
        afterGatewayFilters.set("X-Forwarded-For", "172.19.0.8");
        afterGatewayFilters.set("X-Forwarded-Proto", "https");

        HttpHeaders out = filter.filter(afterGatewayFilters, exchange("172.19.0.8", "203.0.113.7"));

        assertThat(out.get("X-Forwarded-For")).containsExactly("203.0.113.7");
        assertThat(out.getFirst("X-Forwarded-Proto")).isEqualTo("https");
    }

    @Test
    void spoofedHeaderFromUntrustedClientIsReplacedByRemoteAddress() {
        HttpHeaders out = filter.filter(new HttpHeaders(), exchange("203.0.113.9", "1.1.1.1"));
        assertThat(out.get("X-Forwarded-For")).containsExactly("203.0.113.9");
    }
}
