package com.microinvent.report.job;

import com.microinvent.common.context.TenantContext;
import com.microinvent.tenant.starter.TenantProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Chạy một job cho từng tenant: set TenantContext (job chạy ngoài HTTP request) rồi khóa ShedLock tên {@code name}
 * trong DB tenant đó. Tenant lỗi không chặn tenant khác.
 */
@Component
public class TenantJobRunner {

    private static final Logger log = LoggerFactory.getLogger(TenantJobRunner.class);

    private final Set<String> tenants;
    private final LockingTaskExecutor locks;
    private final Clock clock;

    public TenantJobRunner(TenantProperties props, LockingTaskExecutor locks, Clock clock) {
        Set<String> all = new LinkedHashSet<>(props.getTenants());
        all.add(props.getDefaultTenant());
        this.tenants = all;
        this.locks = locks;
        this.clock = clock;
    }

    /**
     * @param lockAtMost thời gian giữ khóa tối đa (instance chết giữa chừng thì sau mốc này instance khác chạy được)
     * @param lockAtLeast giữ khóa tối thiểu – chặn instance khác chạy lại ngay khi đồng hồ lệch nhau
     */
    public void forEachTenant(String name, Duration lockAtMost, Duration lockAtLeast, Consumer<String> task) {
        for (String tenant : tenants) {
            TenantContext.set(tenant);
            try {
                locks.executeWithLock((Runnable) () -> task.accept(tenant),
                        new LockConfiguration(clock.instant(), name, lockAtMost, lockAtLeast));
            } catch (RuntimeException ex) {
                log.warn("Job {} tenant {}: {}", name, tenant, ex.toString());
            } finally {
                TenantContext.clear();
            }
        }
    }
}
