package com.microinvent.identity.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.identity.domain.Role;
import com.microinvent.identity.domain.User;
import com.microinvent.identity.domain.UserWarehouse;
import com.microinvent.identity.repository.UserRepository;
import com.microinvent.identity.web.dto.WarehouseRecipientResponse;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UserScopeServiceTest {

    private UserRepository users;
    private UserScopeService service;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        service = new UserScopeService(users);
    }

    private static User user(int id, String roleCode, boolean all, Integer warehouseId, boolean canWrite) {
        Role role = new Role();
        role.setCode(roleCode);
        role.setAllWarehouses(all);
        User u = new User();
        u.setId(id);
        u.setUsername("u" + id);
        u.setFullName("User " + id);
        u.setEmail("u" + id + "@x.vn");
        u.setRole(role);
        if (warehouseId != null) {
            UserWarehouse w = new UserWarehouse();
            w.setId(new UserWarehouse.Id(id, warehouseId));
            w.setUser(u);
            w.setCanWrite(canWrite);
            u.getWarehouses().add(w);
        }
        return u;
    }

    @Test
    void recipientsNormalizeRolesAndReportWriteAccess() {
        when(users.findRecipientsOfWarehouse(eq(2), eq(false), eq(Set.of("STOREKEEPER", "MANAGER"))))
                .thenReturn(List.of(user(1, "MANAGER", true, null, false), user(7, "STOREKEEPER", false, 2, false)));

        List<WarehouseRecipientResponse> r = service.recipientsOfWarehouse(2, List.of(" storekeeper", "MANAGER", ""));

        assertThat(r).extracting(WarehouseRecipientResponse::id).containsExactly(1, 7);
        assertThat(r.get(0).allWarehouses()).isTrue();
        assertThat(r.get(0).canWrite()).isTrue();
        assertThat(r.get(1).canWrite()).isFalse();
    }

    @Test
    void noRolesMeansAnyRole() {
        when(users.findRecipientsOfWarehouse(eq(3), eq(true), eq(Set.of("_")))).thenReturn(List.of());
        assertThat(service.recipientsOfWarehouse(3, null)).isEmpty();
        verify(users).findRecipientsOfWarehouse(3, true, Set.of("_"));
    }

    @Test
    void invalidWarehouseRejected() {
        assertThatThrownBy(() -> service.recipientsOfWarehouse(0, null))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}
