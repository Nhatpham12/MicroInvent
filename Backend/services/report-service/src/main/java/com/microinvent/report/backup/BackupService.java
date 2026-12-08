package com.microinvent.report.backup;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.report.service.AuditLogWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

/**
 * Backup database của tenant bằng mysqldump (T46, API #71–72, SRS 8.2). Mỗi tenant chỉ một bản chạy tại một thời
 * điểm, kể cả nhiều instance: khóa ShedLock "backup" trong DB report của tenant. Thủ công → chạy nền, trả ngay bản
 * ghi RUNNING; tự động → job hằng ngày. Kết quả ghi backup_logs; file {@code dir/<tenant>/backup_*.sql.gz}.
 *
 * <p>Mật khẩu DB truyền qua file {@code --defaults-extra-file} quyền 600 (không lộ trên dòng lệnh / ps).
 */
@Service
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final int MAX_ERROR = 2000;
    static final String LOCK = "backup";

    /** Một lần backup. fileExists = file còn trên đĩa (có thể đã bị xóa theo hạn lưu). */
    public record BackupView(long id, String triggerType, String status, String fileName, boolean fileExists,
            List<String> databases, Long sizeBytes, LocalDateTime startedAt, LocalDateTime finishedAt,
            Long durationSeconds, Integer triggeredBy, String error) {
    }

    private final BackupDao dao;
    private final BackupProperties props;
    private final LockProvider locks;
    private final Executor executor;
    private final AuditLogWriter audit;
    private final Clock clock;

    public BackupService(BackupDao dao, BackupProperties props, LockProvider locks,
            @Qualifier("backupExecutor") Executor executor, AuditLogWriter audit, Clock clock) {
        this.dao = dao;
        this.props = props;
        this.locks = locks;
        this.executor = executor;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ API

    public PageResponse<BackupView> history(String status, String triggerType, int page, int size) {
        if (page < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "page phải ≥ 0");
        }
        int s = Math.max(1, Math.min(size, 100));
        String st = upper(status, List.of("RUNNING", "SUCCESS", "FAILED"), "status");
        String tr = upper(triggerType, List.of("AUTO", "MANUAL"), "triggerType");
        long total = dao.count(st, tr);
        List<BackupView> rows = dao.page(st, tr, (int) Math.min((long) page * s, Integer.MAX_VALUE), s).stream()
                .map(this::view).toList();
        return new PageResponse<>(rows, page, s, total, (int) ((total + s - 1) / s));
    }

    /** #72 backup thủ công: trả ngay bản ghi RUNNING, chạy nền. Đang có bản khác chạy → 409. */
    public BackupView startManual() {
        UserContext user = UserContextHolder.get();
        String tenant = currentTenant();
        SimpleLock lock = acquire().orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT,
                "Đang có bản backup khác chạy, vui lòng đợi"));
        long id;
        try {
            id = dao.insertRunning("MANUAL", user.userId() == null ? null : user.userId().intValue(), now());
        } catch (RuntimeException ex) {
            lock.unlock();
            throw ex;
        }
        try {
            executor.execute(() -> {
                TenantContext.set(tenant);
                try {
                    run(id, tenant);
                } finally {
                    unlockQuietly(lock);
                    TenantContext.clear();
                }
            });
        } catch (TaskRejectedException ex) {
            unlockQuietly(lock);
            dao.markFailed(id, null, "Hệ thống đang bận, vui lòng thử lại sau", now());
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "Hệ thống đang bận, vui lòng thử lại sau");
        }
        audit.recordLocal("BACKUP", "BACKUP", String.valueOf(id), Map.of("triggerType", "MANUAL"));
        return view(dao.find(id).orElseThrow());
    }

    /** Backup tự động cho tenant hiện tại (job hằng ngày). Đang có bản khác chạy thì bỏ qua lượt này. */
    public Optional<BackupView> runScheduledForCurrentTenant() {
        String tenant = currentTenant();
        Optional<SimpleLock> lock = acquire();
        if (lock.isEmpty()) {
            log.info("Backup tự động tenant {}: đang có bản khác chạy, bỏ qua", tenant);
            return Optional.empty();
        }
        try {
            long id = dao.insertRunning("AUTO", null, now());
            run(id, tenant);
            return dao.find(id).map(this::view);
        } finally {
            unlockQuietly(lock.get());
        }
    }

    // ------------------------------------------------------------------ chạy mysqldump

    void run(long id, String tenant) {
        List<String> wanted = props.services().stream().map(s -> s + "_" + tenant).toList();
        List<String> databases;
        try {
            databases = dao.existingDatabases(wanted);
        } catch (RuntimeException ex) {
            dao.markFailed(id, null, "Không đọc được danh sách database: " + ex.getMessage(), now());
            return;
        }
        String dbList = String.join(",", databases);
        if (databases.isEmpty()) {
            dao.markFailed(id, null, "Không có database nào của tenant " + tenant, now());
            return;
        }
        Path dir = tenantDir(tenant);
        Path target = dir.resolve("backup_" + tenant + "_" + now().format(FILE_TS) + "_" + id + ".sql.gz");
        Path tmp = dir.resolve(target.getFileName() + ".part");
        Path cred = null;
        Path err = null;
        try {
            Files.createDirectories(dir);
            cred = credentialsFile(dir);
            err = Files.createTempFile(dir, "backup-" + id + "-", ".err");
            Result r = exec(steps(cred, tenant, databases, dao.showCreateTable("report_" + tenant, "shedlock")),
                    tmp, err);
            if (r.timedOut()) {
                dao.markFailed(id, dbList, "Quá thời gian " + props.timeout().toMinutes() + " phút", now());
            } else if (r.exitCode() != 0) {
                dao.markFailed(id, dbList, "mysqldump lỗi (exit " + r.exitCode() + "): " + tail(err), now());
            } else {
                ownerOnly(tmp);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                dao.markSuccess(id, target.toString(), dbList, Files.size(target), now());
                cleanupOld(dir);
            }
        } catch (IOException ex) {
            String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            log.warn("Backup {} tenant {} lỗi: {}", id, tenant, msg);
            dao.markFailed(id, dbList, truncate("Không chạy được backup: " + msg), now());
        } catch (RuntimeException ex) {
            log.error("Backup {} tenant {} lỗi", id, tenant, ex);
            dao.markFailed(id, dbList, truncate("Lỗi backup: " + ex), now());
        } finally {
            deleteQuietly(tmp);
            deleteQuietly(cred);
            deleteQuietly(err);
        }
    }

    record Result(int exitCode, boolean timedOut) {
    }

    /**
     * Một phần của file backup: {@code header} (SQL ghi thẳng vào file) rồi stdout của lệnh {@code cmd} (null =
     * không chạy lệnh).
     */
    record Step(String header, List<String> cmd) {
    }

    /**
     * Các phần ghi nối nhau vào cùng một file .sql.gz:
     * <ol>
     * <li>mysqldump mọi database của tenant, trừ 2 bảng của chính cơ chế backup trong DB report: {@code shedlock}
     * (dump lúc đang chạy sẽ chứa khóa "backup" đang giữ) và {@code backup_logs} (chứa dòng RUNNING của chính bản
     * này);</li>
     * <li>{@code backup_logs} không kèm các dòng RUNNING;</li>
     * <li>{@code CREATE TABLE IF NOT EXISTS shedlock}: restore lên máy mới vẫn có bảng; restore trên máy đang chạy
     * thì giữ nguyên bảng (DROP bảng sẽ làm ShedLock của instance đang chạy không lấy được khóa tới khi restart).</li>
     * </ol>
     *
     * @param shedlockDdl {@code SHOW CREATE TABLE shedlock} của DB report, null nếu không đọc được
     */
    List<Step> steps(Path credentials, String tenant, List<String> databases, String shedlockDdl) {
        String reportDb = "report_" + tenant;
        boolean hasReport = databases.contains(reportDb);
        List<String> main = base(credentials);
        if (hasReport) {
            main.add("--ignore-table=" + reportDb + ".shedlock");
            main.add("--ignore-table=" + reportDb + ".backup_logs");
        }
        main.add("--databases");
        main.addAll(databases);
        List<Step> steps = new ArrayList<>();
        steps.add(new Step(null, main));
        if (hasReport) {
            String use = "\nUSE `" + reportDb + "`;\n";
            List<String> logs = base(credentials);
            logs.addAll(List.of("--where=status <> 'RUNNING'", reportDb, "backup_logs"));
            steps.add(new Step(use, logs));
            if (shedlockDdl != null && shedlockDdl.startsWith("CREATE TABLE ")) {
                steps.add(new Step(use + "CREATE TABLE IF NOT EXISTS "
                        + shedlockDdl.substring("CREATE TABLE ".length()) + ";\n", null));
            }
        }
        return steps;
    }

    private List<String> base(Path credentials) {
        List<String> cmd = new ArrayList<>();
        cmd.add(props.command());
        // --defaults-extra-file phải là tham số đầu tiên
        cmd.add("--defaults-extra-file=" + credentials);
        cmd.add("--host=" + props.host());
        cmd.add("--port=" + props.port());
        cmd.addAll(List.of("--single-transaction", "--quick", "--routines", "--triggers", "--hex-blob",
                "--no-tablespaces", "--default-character-set=utf8mb4"));
        cmd.addAll(props.extraArgs());
        return cmd;
    }

    /**
     * Chạy lần lượt các lệnh, stdout nén gzip vào {@code out}; lệnh lỗi thì dừng. Tổng thời gian quá
     * {@code timeout} thì kill.
     */
    Result exec(List<Step> steps, Path out, Path errFile) throws IOException {
        long deadline = System.nanoTime() + props.timeout().toNanos();
        try (OutputStream gz = new GZIPOutputStream(Files.newOutputStream(out), 64 * 1024)) {
            for (Step step : steps) {
                if (step.header() != null) {
                    gz.write(step.header().getBytes(StandardCharsets.UTF_8));
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return new Result(-1, true);
                }
                if (step.cmd() == null) {
                    continue;
                }
                Result r = execOne(step.cmd(), gz, errFile, left);
                if (r.timedOut() || r.exitCode() != 0) {
                    return r;
                }
            }
        }
        return new Result(0, false);
    }

    private Result execOne(List<String> cmd, OutputStream gz, Path errFile, long timeoutNanos) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.appendTo(errFile.toFile()))
                .redirectInput(ProcessBuilder.Redirect.from(new java.io.File(nullDevice())));
        Process p = pb.start();
        AtomicBoolean timedOut = new AtomicBoolean();
        Thread watchdog = Thread.ofVirtual().start(() -> {
            try {
                if (!p.waitFor(timeoutNanos, TimeUnit.NANOSECONDS)) {
                    timedOut.set(true);
                    p.destroyForcibly();
                }
            } catch (InterruptedException ignore) {
                Thread.currentThread().interrupt();
            }
        });
        try (InputStream in = p.getInputStream()) {
            in.transferTo(gz);
        } catch (IOException ex) {
            p.destroyForcibly();
            throw ex;
        }
        try {
            int code = p.waitFor();
            watchdog.interrupt();
            return new Result(code, timedOut.get());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new IOException("Bị ngắt khi chờ mysqldump", ex);
        }
    }

    /** File backup chứa toàn bộ dữ liệu tenant (kể cả hash mật khẩu) → chỉ chủ sở hữu đọc được (600). */
    static void ownerOnly(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ex) {
            // Windows (máy dev): không có quyền POSIX
        }
    }

    private Path credentialsFile(Path dir) throws IOException {
        Path f;
        try {
            f = Files.createTempFile(dir, ".my-", ".cnf",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException ex) {
            f = Files.createTempFile(dir, ".my-", ".cnf"); // Windows (máy dev)
        }
        String user = props.username() == null ? "root" : props.username();
        String pass = props.password() == null ? "" : props.password();
        Files.writeString(f, "[client]\nuser=" + quote(user) + "\npassword=" + quote(pass) + "\n",
                StandardCharsets.UTF_8);
        return f;
    }

    /** Giá trị trong option file: bọc nháy kép, escape \ và ". */
    static String quote(String v) {
        return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** Xóa file backup quá hạn lưu (chỉ file do service tạo: backup_*.sql.gz). */
    void cleanupOld(Path dir) {
        if (props.retentionDays() <= 0) {
            return;
        }
        Instant cutoff = clock.instant().minus(Duration.ofDays(props.retentionDays()));
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(f -> f.getFileName().toString().startsWith("backup_")
                    && f.getFileName().toString().endsWith(".sql.gz")).forEach(f -> {
                        try {
                            FileTime t = Files.getLastModifiedTime(f);
                            if (t.toInstant().isBefore(cutoff)) {
                                Files.delete(f);
                                log.info("Xóa backup quá hạn {}", f.getFileName());
                            }
                        } catch (IOException ex) {
                            log.warn("Không xóa được {}: {}", f, ex.toString());
                        }
                    });
        } catch (IOException ex) {
            log.warn("Không dọn được thư mục backup {}: {}", dir, ex.toString());
        }
    }

    // ------------------------------------------------------------------ tiện ích

    private Optional<SimpleLock> acquire() {
        LocalDateTime now = now();
        // bản RUNNING bỏ dở quá thời gian tối đa → FAILED (không chặn mãi)
        dao.failStale(now.minus(props.timeout()).minusMinutes(5), now);
        return locks.lock(new LockConfiguration(clock.instant(), LOCK, props.timeout().plusMinutes(5),
                Duration.ZERO));
    }

    private BackupView view(BackupDao.BackupLog b) {
        String fileName = b.filePath() == null ? null : Path.of(b.filePath()).getFileName().toString();
        boolean exists = b.filePath() != null && Files.isRegularFile(Path.of(b.filePath()));
        Long duration = b.finishedAt() == null ? null : Duration.between(b.startedAt(), b.finishedAt()).toSeconds();
        List<String> dbs = b.databases() == null || b.databases().isBlank() ? List.of()
                : Arrays.asList(b.databases().split(","));
        return new BackupView(b.id(), b.triggerType(), b.status(), fileName, exists, dbs, b.sizeBytes(),
                b.startedAt(), b.finishedAt(), duration, b.triggeredBy(), b.error());
    }

    private Path tenantDir(String tenant) {
        return Path.of(props.dir()).toAbsolutePath().normalize().resolve(tenant);
    }

    private static String currentTenant() {
        String tenant = TenantContext.get();
        if (tenant == null || !SAFE_NAME.matcher(tenant).matches()) {
            throw new BusinessException(ErrorCode.TENANT_NOT_FOUND);
        }
        return tenant;
    }

    private static String upper(String v, List<String> allowed, String name) {
        if (v == null || v.isBlank()) {
            return null;
        }
        String u = v.trim().toUpperCase(java.util.Locale.ROOT);
        if (!allowed.contains(u)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, name + " phải là " + String.join(", ", allowed));
        }
        return u;
    }

    private static String tail(Path err) {
        try {
            String s = Files.readString(err, StandardCharsets.UTF_8).trim();
            return truncate(s.length() > MAX_ERROR ? s.substring(s.length() - MAX_ERROR) : s);
        } catch (IOException ex) {
            return "(không đọc được stderr)";
        }
    }

    private static String truncate(String s) {
        return s == null || s.length() <= MAX_ERROR ? s : s.substring(0, MAX_ERROR);
    }

    private static String nullDevice() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows") ? "NUL" : "/dev/null";
    }

    private static void unlockQuietly(SimpleLock lock) {
        try {
            lock.unlock();
        } catch (RuntimeException ex) {
            log.warn("Không mở được khóa backup: {}", ex.toString());
        }
    }

    private static void deleteQuietly(Path p) {
        if (p == null) {
            return;
        }
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignore) {
            // bỏ qua
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
