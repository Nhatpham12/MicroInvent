package com.microinvent.report.export;

import static org.assertj.core.api.Assertions.assertThat;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.microinvent.report.export.ReportDocument.Kind;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class ExportRenderersTest {

    static ReportDocument doc(int rows) {
        ReportDocument.TableBuilder t = new ReportDocument.TableBuilder("Tồn kho").text("Mã kho").text("Tên SP")
                .text("Trống").col("Tồn thực", Kind.INT).col("Giá trị tồn", Kind.MONEY).col("Ngày", Kind.DATE)
                .col("Lúc", Kind.DATETIME);
        for (int i = 0; i < rows; i++) {
            t.row("HN01", "Chuột không dây " + i, null, 10 + i, new BigDecimal("1250000.50"),
                    LocalDate.of(2026, 11, 30), LocalDateTime.of(2026, 11, 30, 9, 15));
        }
        t.row("=HYPERLINK(\"http://x\")", "Bàn phím", null, 1, BigDecimal.ONE, null, null);
        return new ReportDocument("Báo cáo tồn kho", List.of(new ReportDocument.Meta("Người xuất", "quản lý")),
                List.of(t.dropEmptyText().build(),
                        new ReportDocument.TableBuilder("Trống rỗng").text("A").build()));
    }

    @Test
    void dropEmptyTextRemovesOnlyAllBlankTextColumns() {
        ReportDocument.Table t = doc(2).tables().get(0);
        assertThat(t.columns()).extracting(ReportDocument.Column::header)
                .containsExactly("Mã kho", "Tên SP", "Tồn thực", "Giá trị tồn", "Ngày", "Lúc");
        assertThat(t.rows().get(0)).hasSize(6);
    }

    @Test
    void xlsxHasInfoSheetTypedCellsAndNoFormulas() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new XlsxRenderer().render(doc(3), out);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(3);
            assertThat(wb.getSheetAt(0).getSheetName()).isEqualTo("Thông tin");
            assertThat(wb.getSheetAt(0).getRow(0).getCell(0).getStringCellValue()).isEqualTo("Báo cáo tồn kho");
            Sheet s = wb.getSheet("Tồn kho");
            assertThat(s.getRow(0).getCell(1).getStringCellValue()).isEqualTo("Tên SP");
            assertThat(s.getRow(1).getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(s.getRow(1).getCell(2).getNumericCellValue()).isEqualTo(10);
            assertThat(s.getRow(1).getCell(3).getNumericCellValue()).isEqualTo(1250000.5);
            assertThat(s.getRow(1).getCell(4).getLocalDateTimeCellValue().toLocalDate())
                    .isEqualTo(LocalDate.of(2026, 11, 30));
            assertThat(s.getRow(4).getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(s.getRow(4).getCell(0).getStringCellValue()).startsWith("=HYPERLINK");
            assertThat(s.getPaneInformation().isFreezePane()).isTrue();
        }
    }

    @Test
    void sheetNamesAreSafeUniqueAndShort() {
        Set<String> used = new HashSet<>();
        assertThat(XlsxRenderer.sheetName("Nhập/xuất [kho]", used)).isEqualTo("Nhập_xuất _kho_");
        String longName = "Một tên sheet rất dài vượt quá ba mươi mốt ký tự";
        String a = XlsxRenderer.sheetName(longName, used);
        String b = XlsxRenderer.sheetName(longName, used);
        assertThat(a).hasSize(31);
        assertThat(b).hasSizeLessThanOrEqualTo(31).endsWith("(2)");
    }

    @Test
    void pdfEmbedsVietnameseTextAndCapsRows() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new PdfRenderer(2).render(doc(5), out);
        byte[] bytes = out.toByteArray();
        assertThat(new String(bytes, 0, 5)).isEqualTo("%PDF-");
        PdfReader reader = new PdfReader(bytes);
        try {
            String text = new PdfTextExtractor(reader).getTextFromPage(1);
            assertThat(text).contains("Báo cáo tồn kho").contains("Chuột không dây 0").contains("1.250.001")
                    .contains("30/11/2026").contains("Chỉ in 2 / 6").contains("Không có dữ liệu")
                    .doesNotContain("Chuột không dây 3");
        } finally {
            reader.close();
        }
    }

    @Test
    void pdfNumberFormatIsVietnamese() {
        assertThat(PdfRenderer.format(new BigDecimal("1234567.4"), Kind.MONEY)).isEqualTo("1.234.567");
        assertThat(PdfRenderer.format(new BigDecimal("12.5"), Kind.DECIMAL)).isEqualTo("12,5");
        assertThat(PdfRenderer.format(1234L, Kind.INT)).isEqualTo("1.234");
        assertThat(PdfRenderer.format(null, Kind.TEXT)).isEmpty();
    }

    @Test
    void parseTypeAndFormat() {
        assertThat(ReportExportType.parse("import-export")).isEqualTo(ReportExportType.IMPORT_EXPORT);
        assertThat(ReportExportType.parse("warehouses/compare")).isEqualTo(ReportExportType.WAREHOUSE_COMPARE);
        assertThat(ExportFormat.parse("excel")).isEqualTo(ExportFormat.XLSX);
        assertThat(ExportFormat.parse("Pdf")).isEqualTo(ExportFormat.PDF);
    }
}
