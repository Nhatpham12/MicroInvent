package com.microinvent.report.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.report.service.AuditLogWriter;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

/**
 * Test cần shell (script giả mysqldump) chỉ chạy trên Linux / macOS (CI, Docker); phần khóa, 409, chọn DB,
 * dựng lệnh, dọn file cũ chạy được cả trên Windows.
 */
class BackupServiceTest {

    static final Path NO_SHELL = Path.of("mysqldump");

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 10, 0);

    @TempDir
    Path tmp;

    BackupDao dao = mock(BackupDao.class);
    LockProvider locks = mock(LockProvider.class);
    SimpleLock lock = mock(SimpleLock.class);
    AuditLogWriter audit = mock(AuditLogWriter.class);
    List<Runnable> submitted = new ArrayList<>();

    @BeforeEach
    void setUp() {
        TenantContext.set("tigernet");
        UserContextHolder.set(new UserContext(1L, "admin", Set.of("ADMIN"), Set.of(), true, null));
        when(locks.lock(any())).thenReturn(Optional.of(lock));
        when(dao.existingDatabases(any())).thenReturn(List.of("catalog_tigernet", "report_tigernet"));
        when(dao.showCreateTable("report_tigernet", "shedlock")).thenReturn("CREATE TABLE `shedlock` (x INT)");
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
        UserContextHolder.clear();
    }

    /** Script giả mysqldump: in tham số + nội dung option file ra stdout, exit theo biến. */
    Path script(String body) throws Exception {
        Path s = tmp.resolve("fake-dump.sh");
        Files.writeString(s, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(s, PosixFilePermissions.fromString("rwx------"));
        return s;
    }

    BackupService service(Path command, Duration timeout, int retentionDays) {
        BackupProperties props = new BackupProperties(true, null, tmp.resolve("backups").toString(),
                command.toString(), "db", 3307, "root", "p\"w", List.of("catalog", "report", "file"), retentionDays,
                timeout, List.of("--column-statistics=0"));
        return new BackupService(dao, props, locks, submitted::add, audit, CLOCK);
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void manualBackupRunsInBackgroundDumpsExistingDatabasesAndUnlocks() throws Exception {
        when(dao.insertRunning("MANUAL", 1, NOW)).thenReturn(5L);
        when(dao.find(5L)).thenReturn(Optional.of(new BackupDao.BackupLog(5, "MANUAL", "RUNNING", null, null, null,
                NOW, null, 1, null)));
        Path cmd = script("echo \"-- dump $*\"; cat \"${1#--defaults-extra-file=}\"");
        BackupService service = service(cmd, Duration.ofMinutes(1), 14);

        BackupService.BackupView v = service.startManual();
        assertThat(v.status()).isEqualTo("RUNNING");
        verify(audit).recordLocal(eq("BACKUP"), eq("BACKUP"), eq("5"), any());
        verify(dao, never()).existingDatabases(any());

        TenantContext.clear();
        submitted.get(0).run();
        verify(dao).existingDatabases(List.of("catalog_tigernet", "report_tigernet", "file_tigernet"));
        ArgumentCaptor<String> path = ArgumentCaptor.forClass(String.class);
        verify(dao).markSuccess(eq(5L), path.capture(), eq("catalog_tigernet,report_tigernet"), anyLong(), eq(NOW));
        verify(lock).unlock();
        Path file = Path.of(path.getValue());
        assertThat(file.getFileName().toString()).isEqualTo("backup_tigernet_20261130_100000_5.sql.gz");
        String sql;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(Files.readAllBytes(file)))) {
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(sql).contains("--host=db --port=3307 --single-transaction")
                .contains("--ignore-table=report_tigernet.shedlock --ignore-table=report_tigernet.backup_logs "
                        + "--databases catalog_tigernet report_tigernet")
                .contains("USE `report_tigernet`;\n-- dump").contains("--where=status <> 'RUNNING' report_tigernet "
                        + "backup_logs")
                .contains("CREATE TABLE IF NOT EXISTS `shedlock` (x INT);")
                .contains("password=\"p\\\"w\"").doesNotContain("--password");
        assertThat(Files.getPosixFilePermissions(file)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        // file mật khẩu tạm đã bị xóa
        try (var files = Files.list(file.getParent())) {
            assertThat(files.map(f -> f.getFileName().toString())).containsExactly(file.getFileName().toString());
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void failedDumpKeepsStderrAndRemovesPartialFile() throws Exception {
        when(dao.insertRunning("AUTO", null, NOW)).thenReturn(6L);
        BackupService service = service(script("echo partial; echo 'Access denied for user' >&2; exit 2"),
                Duration.ofMinutes(1), 14);
        service.runScheduledForCurrentTenant();
        verify(dao).markFailed(eq(6L), eq("catalog_tigernet,report_tigernet"),
                contains("exit 2): Access denied for user"), eq(NOW));
        verify(dao, never()).markSuccess(anyLong(), any(), any(), anyLong(), any());
        verify(lock).unlock();
        try (var files = Files.list(tmp.resolve("backups").resolve("tigernet"))) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void timeoutKillsDump() throws Exception {
        when(dao.insertRunning("AUTO", null, NOW)).thenReturn(7L);
        BackupService service = service(script("exec sleep 30"), Duration.ofMillis(300), 14);
        long start = System.nanoTime();
        service.runScheduledForCurrentTenant();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        verify(dao).markFailed(eq(7L), anyString(), contains("Quá thời gian"), eq(NOW));
    }

    @Test
    void busyLockGives409ForManualAndSkipsScheduled() throws Exception {
        when(locks.lock(any())).thenReturn(Optional.empty());
        BackupService service = service(NO_SHELL, Duration.ofMinutes(1), 14);
        assertThatThrownBy(service::startManual).extracting("code").isEqualTo(ErrorCode.CONFLICT);
        assertThat(service.runScheduledForCurrentTenant()).isEmpty();
        verify(dao, never()).insertRunning(any(), any(), any());
        verify(dao, org.mockito.Mockito.times(2)).failStale(any(), eq(NOW));
    }

    @Test
    void noDatabaseFails() throws Exception {
        when(dao.existingDatabases(any())).thenReturn(List.of());
        when(dao.insertRunning("AUTO", null, NOW)).thenReturn(8L);
        service(NO_SHELL, Duration.ofMinutes(1), 14).runScheduledForCurrentTenant();
        verify(dao).markFailed(eq(8L), isNull(), contains("Không có database"), eq(NOW));
    }

    @Test
    void cleanupDeletesOnlyOldBackupFiles() throws Exception {
        Path d = tmp.resolve("keep");
        Files.createDirectories(d);
        Path old = Files.writeString(d.resolve("backup_tigernet_old.sql.gz"), "x");
        Path fresh = Files.writeString(d.resolve("backup_tigernet_new.sql.gz"), "x");
        Path other = Files.writeString(d.resolve("notes.txt"), "x");
        Files.setLastModifiedTime(old, FileTime.from(CLOCK.instant().minus(Duration.ofDays(15))));
        Files.setLastModifiedTime(other, FileTime.from(CLOCK.instant().minus(Duration.ofDays(30))));
        Files.setLastModifiedTime(fresh, FileTime.from(CLOCK.instant().minus(Duration.ofDays(2))));
        service(NO_SHELL, Duration.ofMinutes(1), 14).cleanupOld(d);
        assertThat(old).doesNotExist();
        assertThat(fresh).exists();
        assertThat(other).exists();
    }

    @Test
    void stepsSkipReportOnlyTablesWhenReportDbMissing() {
        BackupService service = service(NO_SHELL, Duration.ofMinutes(1), 14);
        List<BackupService.Step> steps = service.steps(Path.of("c.cnf"), "tigernet", List.of("catalog_tigernet"),
                "CREATE TABLE `shedlock` (x INT)");
        assertThat(steps).hasSize(1);
        assertThat(steps.get(0).cmd()).startsWith("mysqldump", "--defaults-extra-file=c.cnf")
                .endsWith("--column-statistics=0", "--databases", "catalog_tigernet")
                .noneMatch(a -> a.startsWith("--ignore-table"));
        List<BackupService.Step> withReport = service.steps(Path.of("c.cnf"), "tigernet",
                List.of("catalog_tigernet", "report_tigernet"), "CREATE TABLE `shedlock` (x INT)");
        assertThat(withReport).hasSize(3);
        assertThat(withReport.get(2).cmd()).isNull();
        assertThat(withReport.get(2).header()).endsWith("CREATE TABLE IF NOT EXISTS `shedlock` (x INT);\n");
        assertThat(service.steps(Path.of("c.cnf"), "tigernet", List.of("report_tigernet"), null)).hasSize(2);
        assertThat(withReport.get(1).header()).isEqualTo("\nUSE `report_tigernet`;\n");
    }

    @Test
    void quoteEscapesOptionFileValue() {
        assertThat(BackupService.quote("a\\b\"c")).isEqualTo("\"a\\\\b\\\"c\"");
    }
}
