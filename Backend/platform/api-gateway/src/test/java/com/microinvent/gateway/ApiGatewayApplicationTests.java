package com.microinvent.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.microinvent.gateway.filter.ClientIpHeaderFilter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.filter.headers.ForwardedHeadersFilter;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.cloud.gateway.filter.headers.RemoveForwardedHeadersFilter;
import org.springframework.cloud.gateway.filter.headers.XForwardedHeadersFilter;

@SpringBootTest(properties = {"eureka.client.enabled=false",
		"microinvent.jwt.secret=gateway-context-test-secret-gateway-context-test"})
class ApiGatewayApplicationTests {

	@Autowired
	List<HttpHeadersFilter> headersFilters;

	@Test
	void contextLoads() {
	}

	/** Service chỉ nhận X-Forwarded-For (IP client thật), không nhận "Forwarded: for=<IP proxy>" (PR #18 mục 1, 6). */
	@Test
	void forwardedHeaderIsRemovedAndXForwardedKept() {
		assertThat(headersFilters).noneMatch(ForwardedHeadersFilter.class::isInstance);
		assertThat(headersFilters).anyMatch(RemoveForwardedHeadersFilter.class::isInstance);
		assertThat(headersFilters).anyMatch(XForwardedHeadersFilter.class::isInstance);
		// Ghi X-Forwarded-For = IP client thật, chạy sau XForwardedHeadersFilter
		assertThat(headersFilters).filteredOn(ClientIpHeaderFilter.class::isInstance).singleElement()
				.matches(f -> ((ClientIpHeaderFilter) f).getOrder() > headersFilters.stream()
						.filter(XForwardedHeadersFilter.class::isInstance)
						.mapToInt(x -> ((XForwardedHeadersFilter) x).getOrder()).max().orElseThrow());
	}

}
