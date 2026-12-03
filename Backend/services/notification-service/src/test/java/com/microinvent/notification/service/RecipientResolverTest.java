package com.microinvent.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.notification.client.IdentityClient;
import com.microinvent.notification.domain.Notification;
import com.microinvent.notification.web.internal.CreateNotificationRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RecipientResolverTest {

    private IdentityClient identity;
    private RecipientResolver resolver;

    @BeforeEach
    void setUp() {
        identity = mock(IdentityClient.class);
        resolver = new RecipientResolver(identity);
    }

    private static CreateNotificationRequest req(List<Integer> userIds, Integer warehouseId, List<String> roles) {
        return new CreateNotificationRequest(userIds, warehouseId, Notification.Type.DEBT_OVERDUE, "Nợ quá hạn",
                null, "EXPORT_SLIP", 5, roles, null);
    }

    @Test
    void explicitUserIdsWinAndAreDeduplicated() {
        assertThat(resolver.resolve(req(List.of(3, 4, 3), 1, null))).containsExactly(3, 4);
        verifyNoInteractions(identity);
    }

    @Test
    void warehouseFanOutUsesIdentityWithRoleFilter() {
        when(identity.byWarehouse(2, List.of("MANAGER"))).thenReturn(ApiResponse.ok(List.of(
                new IdentityClient.Recipient(1, "admin", "Admin", "a@x", "MANAGER", true, true),
                new IdentityClient.Recipient(9, "ql", "QL", "q@x", "MANAGER", true, true))));

        assertThat(resolver.resolve(req(null, 2, List.of("MANAGER")))).containsExactly(1, 9);
    }

    @Test
    void noRecipientAndNoWarehouseIsValidationError() {
        assertThatThrownBy(() -> resolver.resolve(req(List.of(), null, null)))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void identityDownIs503() {
        when(identity.byWarehouse(anyInt(), any())).thenThrow(new IllegalStateException("connection refused"));
        assertThatThrownBy(() -> resolver.resolve(req(null, 2, null)))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }

    @Test
    void emptyUserIdsNeverMeansWholeWarehouse() {
        assertThatThrownBy(() -> resolver.resolve(req(List.of(), 2, null)))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        verifyNoInteractions(identity);
    }

    @Test
    void identityRejectingRequestIs400Not503() {
        feign.Request request = feign.Request.create(feign.Request.HttpMethod.GET, "/internal/users/by-warehouse/-1",
                java.util.Map.of(), null, java.nio.charset.StandardCharsets.UTF_8, null);
        when(identity.byWarehouse(anyInt(), any())).thenThrow(
                new feign.FeignException.BadRequest("bad", request, null, java.util.Map.of()),
                new feign.FeignException.ServiceUnavailable("down", request, null, java.util.Map.of()));
        assertThatThrownBy(() -> resolver.resolve(req(null, 2, null)))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);

        assertThatThrownBy(() -> resolver.resolve(req(null, 2, null)))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }
}
