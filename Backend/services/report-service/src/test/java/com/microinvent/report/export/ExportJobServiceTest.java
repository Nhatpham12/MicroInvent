package com.microinvent.report.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.microinvent.common.context.TenantContext;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.report.service.AuditLogWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.task.TaskRejectedException;

class ExportJobServiceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 10, 0);

    @TempDir
    Path dir;

    ExportJobDao dao = mock(ExportJobDao.class);
    ReportDocumentBuilder builder = mock(ReportDocumentBuilder.class);
    AuditLogWriter audit = mock(AuditLogWriter.class);
    List<Runnable> submitted = new ArrayList<>();
    Executor executor = submitted::add;
    ExportJobService service;

    static final UserContext MANAGER = new UserContext(7L, "ql", Set.of("MANAGER"), Set.of(1L), false, null);
    static final UserContext STOREKEEPER = new UserContext(8L, "tk", Set.of("STOREKEEPER"), Set.of(1L), false,
            null);

    @BeforeEach
    void setUp() {
        service = service(executor);
        TenantContext.set("tigernet");
        UserContextHolder.set(MANAGER);
    }

    ExportJobService service(Executor ex) {
        ExportProperties props = new ExportProperties(dir.toString(), Duration.ofHours(24), null, 3, 1, 1);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        return new ExportJobService(dao, builder, new XlsxRenderer(), new PdfRenderer(100), props, ex, audit,
                mapper, CLOCK);
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
        UserContextHolder.clear();
    }

    static ExportJobDao.Job job(long id, String status, int owner, String format) {
        return new ExportJobDao.Job(id, "INVENTORY", "{\"groupBy\":\"product\"}", format, status,
                status.equals("DONE") ? ExportJobService.downloadUrl(id) : null, "bao-cao-ton-kho_x.xlsx", 10L,
                null, owner, NOW, null, null, null);
    }

    static ReportDocument doc() {
        return new ReportDocument("Báo cáo tồn kho", List.of(), List.of(new ReportDocument.TableBuilder("Tồn kho")
                .text("Mã").row("SP01").build()));
    }

    @Test
    void createQueuesJobThenRunsInRequesterContextAndWritesFile() throws Exception {
        when(dao.insertIfBelowLimit(eq(3), eq("REVENUE"), anyString(), eq("XLSX"), eq(7), eq(NOW)))
                .thenReturn(OptionalLong.of(11L));
        when(dao.find(11L)).thenReturn(Optional.of(job(11, "QUEUED", 7, "XLSX")));
        when(dao.markRunning(11L, NOW)).thenReturn(true);
        when(builder.build(eq(ReportExportType.REVENUE), any())).thenAnswer(inv -> {
            // chạy trong đúng tenant + người yêu cầu
            assertThat(TenantContext.get()).isEqualTo("tigernet");
            assertThat(UserContextHolder.get().userId()).isEqualTo(7L);
            ExportParams p = inv.getArgument(1);
            assertThat(p.from()).isEqualTo(LocalDate.of(2026, 11, 1));
            assertThat(p.warehouseIds()).containsExactly(1);
            return doc();
        });

        ExportJobService.JobView v = service.create(new ExportJobService.CreateRequest("revenue", "xlsx",
                Map.of("from", "2026-11-01", "warehouseIds", List.of(1), "by", "product")));
        assertThat(v.status()).isEqualTo("QUEUED");
        verify(audit).recordLocal(eq("EXPORT"), eq("REPORT_EXPORT"), eq("11"), any());

        clear(); // thread nền không có context của request
        submitted.get(0).run();
        assertThat(TenantContext.get()).isNull();
        Path file = dir.resolve("tigernet").resolve("export-11.xlsx");
        assertThat(file).exists();
        verify(dao).markDone(eq(11L), eq("/api/v1/reports/exports/11/download"),
                eq("bao-cao-doanh-thu_20261130_1000.xlsx"), eq(Files.size(file)), eq(NOW), eq(NOW.plusHours(24)));
    }

    @Test
    void storekeeperCannotExportFinanceReportButCanExportInventory() {
        UserContextHolder.set(STOREKEEPER);
        assertThatThrownBy(() -> service.create(new ExportJobService.CreateRequest("profit", "pdf", null)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(ErrorCode.FORBIDDEN);
        when(dao.insertIfBelowLimit(anyInt(), anyString(), anyString(), anyString(), anyInt(), any()))
                .thenReturn(OptionalLong.of(1L));
        when(dao.find(1L)).thenReturn(Optional.of(job(1, "QUEUED", 8, "PDF")));
        assertThat(service.create(new ExportJobService.CreateRequest("inventory", "pdf", null)).id()).isEqualTo(1);
    }

    @Test
    void rejectsUnknownParamForbiddenWarehouseAndTooManyJobs() {
        assertThatThrownBy(() -> service.create(new ExportJobService.CreateRequest("inventory", "xlsx",
                Map.of("warehouseId", 1)))).isInstanceOf(BusinessException.class).hasMessageContaining("params");
        assertThatThrownBy(() -> service.create(new ExportJobService.CreateRequest("inventory", "xlsx",
                Map.of("warehouseIds", List.of(2))))).extracting("code").isEqualTo(ErrorCode.WAREHOUSE_FORBIDDEN);
        assertThatThrownBy(() -> service.create(new ExportJobService.CreateRequest("inventory", "docx", null)))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_ERROR);
        verify(dao, never()).insertIfBelowLimit(anyInt(), anyString(), anyString(), anyString(), anyInt(), any());
        when(dao.insertIfBelowLimit(anyInt(), anyString(), anyString(), anyString(), anyInt(), any()))
                .thenReturn(OptionalLong.empty());
        assertThatThrownBy(() -> service.create(new ExportJobService.CreateRequest("inventory", "xlsx", null)))
                .extracting("code").isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
        verify(dao).ensureUserLockRow(7);
    }

    @Test
    void invalidParamValuesAre400BeforeJobIsCreated() {
        UserContextHolder.set(new UserContext(1L, "admin", Set.of("ADMIN"), Set.of(), true, null));
        List<ExportJobService.CreateRequest> bad = List.of(
                new ExportJobService.CreateRequest("transfers", "xlsx", Map.of("statuses", List.of("FOO"))),
                new ExportJobService.CreateRequest("transfers", "xlsx", Map.of("overdueDays", 0)),
                new ExportJobService.CreateRequest("inventory", "xlsx", Map.of("groupBy", "foo")),
                new ExportJobService.CreateRequest("revenue", "xlsx", Map.of("from", "2026-12-01", "to",
                        "2026-11-01")),
                new ExportJobService.CreateRequest("revenue", "xlsx", Map.of("from", "2026-12-31")),
                new ExportJobService.CreateRequest("profit", "xlsx", Map.of("period", "xx")),
                new ExportJobService.CreateRequest("import-export", "xlsx", Map.of("exportBy", "foo")),
                new ExportJobService.CreateRequest("rentals", "pdf", Map.of("state", "foo")),
                new ExportJobService.CreateRequest("rentals", "pdf", Map.of("rentalType", "foo")),
                new ExportJobService.CreateRequest("debts", "pdf", Map.of("overdueDays", -5)),
                new ExportJobService.CreateRequest("debts", "pdf", Map.of("limit", 501)),
                new ExportJobService.CreateRequest("revenue", "pdf", Map.of("limit", 0)));
        for (ExportJobService.CreateRequest r : bad) {
            assertThatThrownBy(() -> service.create(r)).as(r.toString()).extracting("code")
                    .isEqualTo(ErrorCode.VALIDATION_ERROR);
        }
        verify(dao, never()).insertIfBelowLimit(anyInt(), anyString(), anyString(), anyString(), anyInt(), any());
    }

    @Test
    void fullExecutorMarksJobFailed() {
        ExportJobService busy = service(r -> {
            throw new TaskRejectedException("full");
        });
        when(dao.insertIfBelowLimit(anyInt(), anyString(), anyString(), anyString(), anyInt(), any()))
                .thenReturn(OptionalLong.of(5L));
        assertThatThrownBy(() -> busy.create(new ExportJobService.CreateRequest("inventory", "xlsx", null)))
                .extracting("code").isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
        verify(dao).markFailed(eq(5L), anyString(), eq(NOW));
    }

    @Test
    void reportErrorBecomesFailedJobWithMessage() {
        when(dao.markRunning(3L, NOW)).thenReturn(true);
        when(builder.build(any(), any())).thenThrow(new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                "Không đọc được tồn kho hiện tại"));
        service.run(3L, "tigernet", ReportExportType.INVENTORY, ExportFormat.PDF, ExportParams.EMPTY);
        verify(dao).markFailed(3L, "Không đọc được tồn kho hiện tại", NOW);
        assertThat(dir.resolve("tigernet").resolve("export-3.pdf")).doesNotExist();
    }

    @Test
    void jobAlreadyTakenIsSkipped() {
        when(dao.markRunning(3L, NOW)).thenReturn(false);
        service.run(3L, "tigernet", ReportExportType.INVENTORY, ExportFormat.PDF, ExportParams.EMPTY);
        verify(builder, never()).build(any(), any());
    }

    @Test
    void onlyOwnerOrAdminSeesJobAndDownloadNeedsDoneFile() throws Exception {
        when(dao.find(9L)).thenReturn(Optional.of(job(9, "DONE", 99, "XLSX")));
        assertThatThrownBy(() -> service.get(9L)).extracting("code").isEqualTo(ErrorCode.NOT_FOUND);

        UserContextHolder.set(new UserContext(1L, "admin", Set.of("ADMIN"), Set.of(), true, null));
        assertThat(service.get(9L).downloadUrl()).isEqualTo("/api/v1/reports/exports/9/download");
        assertThatThrownBy(() -> service.download(9L)).extracting("code").isEqualTo(ErrorCode.NOT_FOUND);
        Path f = dir.resolve("tigernet").resolve("export-9.xlsx");
        Files.createDirectories(f.getParent());
        Files.writeString(f, "x");
        assertThat(service.download(9L).path()).isEqualTo(f);

        when(dao.find(10L)).thenReturn(Optional.of(job(10, "RUNNING", 1, "XLSX")));
        assertThatThrownBy(() -> service.download(10L)).extracting("code").isEqualTo(ErrorCode.CONFLICT);
        when(dao.find(12L)).thenReturn(Optional.of(job(12, "EXPIRED", 1, "XLSX")));
        assertThatThrownBy(() -> service.download(12L)).hasMessageContaining("hết hạn");
    }

    @Test
    void housekeepingFailsStaleJobsAndDeletesExpiredFiles() throws Exception {
        Path f = dir.resolve("tigernet").resolve("export-4.xlsx");
        Files.createDirectories(f.getParent());
        Files.writeString(f, "x");
        when(dao.failStale(NOW.minusMinutes(30), NOW)).thenReturn(2);
        when(dao.expired(eq(NOW), anyInt())).thenReturn(List.of(job(4, "DONE", 7, "XLSX")));
        assertThat(service.housekeepCurrentTenant()).containsExactly(2, 1);
        assertThat(f).doesNotExist();
        verify(dao).markExpired(4L);
    }

    @Test
    void tenantNameIsValidatedForFilePath() {
        assertThatThrownBy(() -> service.filePath("../etc", 1L, ExportFormat.PDF))
                .isInstanceOf(IllegalStateException.class);
        verify(dao, never()).markDone(anyLong(), any(), any(), anyLong(), any(), any());
    }
}
