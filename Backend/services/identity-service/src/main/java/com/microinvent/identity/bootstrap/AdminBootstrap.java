package com.microinvent.identity.bootstrap;

import com.microinvent.common.context.TenantContext;
import com.microinvent.identity.domain.Role;
import com.microinvent.identity.domain.User;
import com.microinvent.identity.repository.RoleRepository;
import com.microinvent.identity.repository.UserRepository;
import com.microinvent.identity.web.dto.PasswordPolicy;
import com.microinvent.tenant.starter.TenantProperties;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tạo tài khoản ADMIN đầu tiên cho môi trường thật (T52). Môi trường không chạy profile dev thì không có tài khoản
 * demo nào, nên khi đặt {@code BOOTSTRAP_ADMIN_PASSWORD} service sẽ tạo một ADMIN cho mỗi tenant <b>chưa có ADMIN
 * nào</b>. Đã có ADMIN thì bỏ qua hoàn toàn (không đổi mật khẩu), nên để biến này lại sau lần chạy đầu cũng an toàn.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);
    private static final Pattern PASSWORD = Pattern.compile(PasswordPolicy.REGEX);

    private final BootstrapAdminProperties props;
    private final Set<String> tenants;
    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate tx;

    public AdminBootstrap(BootstrapAdminProperties props, TenantProperties tenantProps, UserRepository users,
            RoleRepository roles, PasswordEncoder passwordEncoder, TransactionTemplate tx) {
        this.props = props;
        Set<String> all = new LinkedHashSet<>(tenantProps.getTenants());
        all.add(tenantProps.getDefaultTenant());
        this.tenants = all;
        this.users = users;
        this.roles = roles;
        this.passwordEncoder = passwordEncoder;
        this.tx = tx;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.isEnabled()) {
            return;
        }
        if (!PASSWORD.matcher(props.getPassword()).matches()) {
            // Không làm sập service: chỉ báo rõ trong log để người deploy sửa biến môi trường.
            log.error("BOOTSTRAP_ADMIN_PASSWORD không đạt chính sách mật khẩu ({}) – bỏ qua tạo ADMIN",
                    PasswordPolicy.MESSAGE);
            return;
        }
        for (String tenant : tenants) {
            TenantContext.set(tenant);
            try {
                tx.executeWithoutResult(status -> createIfMissing(tenant));
            } catch (RuntimeException ex) {
                log.warn("Tạo ADMIN đầu tiên cho tenant {} lỗi: {}", tenant, ex.toString());
            } finally {
                TenantContext.clear();
            }
        }
    }

    /** @return true nếu vừa tạo tài khoản */
    boolean createIfMissing(String tenant) {
        if (users.existsByRole_Code("ADMIN")) {
            log.debug("Tenant {} đã có ADMIN – bỏ qua bootstrap", tenant);
            return false;
        }
        String username = props.getUsername().trim();
        String email = props.getEmail().trim();
        if (users.existsByUsernameIgnoreCase(username) || users.existsByEmailIgnoreCase(email)) {
            log.warn("Tenant {} chưa có ADMIN nhưng tên đăng nhập '{}' hoặc email '{}' đã được dùng – bỏ qua",
                    tenant, username, email);
            return false;
        }
        Optional<Role> admin = roles.findByCode("ADMIN");
        if (admin.isEmpty()) {
            log.warn("Tenant {} thiếu vai trò ADMIN (migration V2 chưa chạy?) – bỏ qua", tenant);
            return false;
        }
        User u = new User();
        u.setUsername(username);
        u.setEmail(email);
        u.setFullName(props.getFullName().trim());
        u.setRole(admin.get());
        u.setPasswordHash(passwordEncoder.encode(props.getPassword()));
        users.save(u);
        log.info("Tenant {}: đã tạo tài khoản ADMIN đầu tiên '{}'", tenant, username);
        return true;
    }
}
