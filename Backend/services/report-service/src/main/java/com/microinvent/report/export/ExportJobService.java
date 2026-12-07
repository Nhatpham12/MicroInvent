package com.microinvent.report.export;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.context.TenantContext;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.report.report.ReportScope;
import com.microinvent.report.service.AuditLogWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

/**
 * Job xuất báo cáo ra file (T46, API #74–76). POST tạo job QUEUED rồi chạy nền trên executor riêng: chạy báo cáo với
 * đúng tenant + người yêu cầu (quyền kho y như khi xem trên màn hình), ghi file vào {@code dir/<tenant>/}, cập nhật
 * DONE + link tải. File tự xóa sau {@code retention}. Chỉ người tạo job (hoặc ADMIN) xem / tải được.
 *
 * <p>File nằm trên đĩa của instance đã chạy job: chạy nhiều instance report-service thì {@code dir} phải là volume
 * dùng chung.
 */
@Service
public class ExportJobService {

    private static final Logger log = LoggerFactory.getLogger(ExportJobService.class);
    private static final Pattern SAFE_TENANT = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm");

    public record CreateRequest(String reportType, String format, Map<String, Object> params) {
    }

    /** Trạng thái job trả cho FE. downloadUrl chỉ có khi DONE. */
    public record JobView(long id, String reportType, String format, String status, Map<String, Object> params,
            String fileName, Long fileSize, String downloadUrl, String error, LocalDateTime createdAt,
            LocalDateTime startedAt, LocalDateTime finishedAt, LocalDateTime expiresAt) {
    }

    public record Download(Path path, String fileName, String contentType) {
    }

    private final ExportJobDao dao;
    private final ReportDocumentBuilder builder;
    private final XlsxRenderer xlsx;
    private final PdfRenderer pdf;
    private final ExportProperties props;
    private final Executor executor;
    private final AuditLogWriter audit;
    private final ObjectMapper strictMapper;
    private final ObjectMapper mapper;
    private final Clock clock;

    public ExportJobService(ExportJobDao dao, ReportDocumentBuilder builder, XlsxRenderer xlsx, PdfRenderer pdf,
            ExportProperties props, @Qualifier("reportExportExecutor") Executor executor, AuditLogWriter audit,
            ObjectMapper mapper, Clock clock) {
        this.dao = dao;
        this.builder = builder;
        this.xlsx = xlsx;
        this.pdf = pdf;
        this.props = props;
        this.executor = executor;
        this.audit = audit;
        this.mapper = mapper;
        this.strictMapper = mapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        this.clock = clock;
    }

    // ------------------------------------------------------------------ API

    public JobView create(CreateRequest req) {
        if (req == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu nội dung yêu cầu");
        }
        UserContext user = UserContextHolder.get();
        ReportExportType type = ReportExportType.parse(req.reportType());
        ExportFormat format = ExportFormat.parse(req.format());
        if (!type.allowed(user)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Không có quyền xuất " + type.title().toLowerCase());
        }
        ExportParams params = parseParams(req.params());
        ReportDocumentBuilder.validate(type, params, LocalDate.now(clock));
        ReportScope.of(params.warehouseIds()); // kho không có quyền → 403 ngay, không tạo job
        int userId = userId(user);
        String tenant = TenantContext.get();
        String paramsJson = toJson(req.params() == null ? Map.of() : req.params());
        dao.ensureUserLockRow(userId);
        long id = dao.insertIfBelowLimit(props.maxActivePerUser(), type.name(), paramsJson, format.name(), userId,
                now()).orElseThrow(() -> new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "Đang có "
                        + props.maxActivePerUser() + " file chờ xuất, vui lòng đợi xong rồi xuất tiếp"));
        try {
            executor.execute(() -> runInContext(id, tenant, user, type, format, params));
        } catch (TaskRejectedException ex) {
            dao.markFailed(id, "Hệ thống đang bận, vui lòng thử lại sau", now());
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "Hệ thống đang xuất nhiều file, thử lại sau");
        }
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("reportType", type.name());
        after.put("format", format.name());
        after.put("params", req.params());
        audit.recordLocal("EXPORT", "REPORT_EXPORT", String.valueOf(id), after);
        return get(id);
    }

    public JobView get(long id) {
        return view(load(id));
    }

    public List<JobView> mine(int limit) {
        return dao.recentOf(userId(UserContextHolder.get()), Math.max(1, Math.min(limit, 100))).stream()
                .map(this::view).toList();
    }

    public Download download(long id) {
        ExportJobDao.Job job = load(id);
        switch (job.status()) {
            case "DONE" -> {
            }
            case "EXPIRED" -> throw new BusinessException(ErrorCode.NOT_FOUND, "File đã hết hạn, vui lòng xuất lại");
            case "FAILED" -> throw new BusinessException(ErrorCode.CONFLICT, "Job xuất lỗi: " + job.error());
            default -> throw new BusinessException(ErrorCode.CONFLICT, "File đang được tạo, vui lòng đợi");
        }
        ExportFormat format = ExportFormat.valueOf(job.format());
        Path file = filePath(TenantContext.get(), id, format);
        if (!Files.isRegularFile(file)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Không còn file trên máy chủ, vui lòng xuất lại");
        }
        return new Download(file, job.fileName(), format.contentType());
    }

    // ------------------------------------------------------------------ chạy nền

    private void runInContext(long id, String tenant, UserContext user, ReportExportType type, ExportFormat format,
            ExportParams params) {
        TenantContext.set(tenant);
        UserContextHolder.set(user);
        try {
            run(id, tenant, type, format, params);
        } finally {
            UserContextHolder.clear();
            TenantContext.clear();
        }
    }

    void run(long id, String tenant, ReportExportType type, ExportFormat format, ExportParams params) {
        if (!dao.markRunning(id, now())) {
            return;
        }
        Path target = filePath(tenant, id, format);
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        try {
            ReportDocument doc = builder.build(type, params);
            Files.createDirectories(target.getParent());
            try (OutputStream out = Files.newOutputStream(tmp)) {
                if (format == ExportFormat.XLSX) {
                    xlsx.render(doc, out);
                } else {
                    pdf.render(doc, out);
                }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            LocalDateTime finished = now();
            String fileName = type.slug() + "_" + finished.format(FILE_TS) + "." + format.extension();
            dao.markDone(id, downloadUrl(id), fileName, Files.size(target), finished,
                    finished.plus(props.retention()));
        } catch (BusinessException ex) {
            dao.markFailed(id, ex.getMessage(), now());
        } catch (IOException | UncheckedIOException ex) {
            log.warn("Xuất file job {} lỗi ghi file: {}", id, ex.toString());
            dao.markFailed(id, "Không ghi được file xuất", now());
        } catch (RuntimeException ex) {
            log.error("Xuất file job {} lỗi", id, ex);
            dao.markFailed(id, "Lỗi khi tạo file báo cáo", now());
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignore) {
                // file tạm sẽ bị dọn ở lần sau
            }
        }
    }

    // ------------------------------------------------------------------ dọn dẹp (gọi theo tenant từ job định kỳ)

    /** @return [số job treo đánh lỗi, số file hết hạn đã xóa] */
    public int[] housekeepCurrentTenant() {
        LocalDateTime now = now();
        int stale = dao.failStale(now.minus(props.staleAfter()), now);
        int expired = 0;
        String tenant = TenantContext.get();
        for (ExportJobDao.Job job : dao.expired(now, 500)) {
            try {
                Files.deleteIfExists(filePath(tenant, job.id(), ExportFormat.valueOf(job.format())));
                dao.markExpired(job.id());
                expired++;
            } catch (IOException | RuntimeException ex) {
                log.warn("Không xóa được file xuất {}: {}", job.id(), ex.toString());
            }
        }
        return new int[] {stale, expired};
    }

    // ------------------------------------------------------------------ tiện ích

    private ExportJobDao.Job load(long id) {
        ExportJobDao.Job job = dao.find(id).orElseThrow(() -> notFound(id));
        UserContext user = UserContextHolder.get();
        boolean owner = user.userId() != null && user.userId() == job.requestedBy();
        if (!owner && !user.hasRole("ADMIN")) {
            throw notFound(id); // không lộ job của người khác
        }
        return job;
    }

    private static BusinessException notFound(long id) {
        return new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy job xuất " + id);
    }

    ExportParams parseParams(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return ExportParams.EMPTY;
        }
        try {
            return strictMapper.convertValue(raw, ExportParams.class);
        } catch (IllegalArgumentException ex) {
            String msg = ex.getMessage() == null ? "" : ex.getMessage();
            int cut = msg.indexOf(" (");
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "params không hợp lệ: "
                    + (cut > 0 ? msg.substring(0, cut) : msg));
        }
    }

    private JobView view(ExportJobDao.Job j) {
        return new JobView(j.id(), j.reportType(), j.format(), j.status(), readParams(j.params()), j.fileName(),
                j.fileSize(), "DONE".equals(j.status()) ? downloadUrl(j.id()) : null, j.error(), j.createdAt(),
                j.startedAt(), j.finishedAt(), j.expiresAt());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readParams(String json) {
        try {
            return json == null ? Map.of() : mapper.readValue(json, Map.class);
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    private String toJson(Object v) {
        try {
            return mapper.writeValueAsString(v);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "params không hợp lệ");
        }
    }

    static String downloadUrl(long id) {
        return "/api/v1/reports/exports/" + id + "/download";
    }

    Path filePath(String tenant, long id, ExportFormat format) {
        if (tenant == null || !SAFE_TENANT.matcher(tenant).matches()) {
            throw new IllegalStateException("Tenant không hợp lệ cho đường dẫn file: " + tenant);
        }
        return Path.of(props.dir()).toAbsolutePath().normalize().resolve(tenant)
                .resolve("export-" + id + "." + format.extension());
    }

    private static int userId(UserContext user) {
        if (user.userId() == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return user.userId().intValue();
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
