package com.microinvent.identity.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.TenantContext;
import com.microinvent.identity.domain.Role;
import com.microinvent.identity.domain.User;
import com.microinvent.identity.repository.RoleRepository;
import com.microinvent.identity.repository.UserRepository;
import com.microinvent.tenant.starter.TenantProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class AdminBootstrapTest {

    private final UserRepository users = mock(UserRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final BootstrapAdminProperties props = new BootstrapAdminProperties();
    private final TenantProperties tenantProps = new TenantProperties();
    private final List<String> tenantsSeen = new ArrayList<>();

    /** TransactionTemplate giả: chạy callback ngay, ghi lại tenant đang set lúc mở "transaction". */
    private final TransactionTemplate tx = new TransactionTemplate() {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            tenantsSeen.add(TenantContext.get());
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    };

    private Role adminRole;

    @BeforeEach
    void setUp() {
        adminRole = mock(Role.class);
        when(roles.findByCode("ADMIN")).thenReturn(Optional.of(adminRole));
        tenantProps.setTenants(List.of("tigernet", "demo"));
        tenantProps.setDefaultTenant("tigernet");
    }

    private AdminBootstrap bootstrap() {
        return new AdminBootstrap(props, tenantProps, users, roles, encoder, tx);
    }

    @Test
    void disabledWhenPasswordBlank() {
        bootstrap().run(new DefaultApplicationArguments());
        verify(users, never()).save(any());
        assertThat(tenantsSeen).isEmpty();
    }

    @Test
    void createsAdminForEveryTenantWithoutOne() {
        props.setPassword("Secret123");
        props.setUsername(" root ");
        when(users.existsByRole_Code("ADMIN")).thenReturn(false);

        bootstrap().run(new DefaultApplicationArguments());

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users, times(2)).save(saved.capture());
        User u = saved.getValue();
        assertThat(u.getUsername()).isEqualTo("root");
        assertThat(u.getRole()).isSameAs(adminRole);
        assertThat(encoder.matches("Secret123", u.getPasswordHash())).isTrue();
        assertThat(tenantsSeen).containsExactly("tigernet", "demo");
        assertThat(TenantContext.get()).isNull();
    }

    @Test
    void skipsWhenAdminExists() {
        props.setPassword("Secret123");
        when(users.existsByRole_Code("ADMIN")).thenReturn(true);

        bootstrap().run(new DefaultApplicationArguments());

        verify(users, never()).save(any());
    }

    @Test
    void skipsWhenUsernameTaken() {
        props.setPassword("Secret123");
        when(users.existsByRole_Code("ADMIN")).thenReturn(false);
        when(users.existsByUsernameIgnoreCase("admin")).thenReturn(true);

        assertThat(bootstrap().createIfMissing("tigernet")).isFalse();
        verify(users, never()).save(any());
    }

    @Test
    void weakPasswordIsRejected() {
        props.setPassword("short");

        bootstrap().run(new DefaultApplicationArguments());

        verify(users, never()).save(any());
        assertThat(tenantsSeen).isEmpty();
    }
}
