package com.microinvent.report.export;

import com.microinvent.report.export.ReportDocument.Column;
import com.microinvent.report.export.ReportDocument.Kind;
import com.microinvent.report.export.ReportDocument.Table;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Ghi {@link ReportDocument} ra .xlsx: sheet "Thông tin" (tiêu đề + bộ lọc) và mỗi bảng một sheet có dòng tiêu đề
 * cố định, bộ lọc tự động, định dạng số / tiền / ngày. Dùng SXSSF (ghi dần ra đĩa) để báo cáo lớn không tốn RAM.
 */
@Component
public class XlsxRenderer {

    static final int MAX_COL_WIDTH = 60 * 256;

    public void render(ReportDocument doc, OutputStream out) throws IOException {
        SXSSFWorkbook wb = new SXSSFWorkbook(200);
        try {
            Styles st = new Styles(wb);
            Set<String> usedNames = new HashSet<>();
            writeInfo(wb.createSheet(sheetName("Thông tin", usedNames)), doc, st);
            for (Table t : doc.tables()) {
                writeTable((SXSSFSheet) wb.createSheet(sheetName(t.name(), usedNames)), t, st);
            }
            wb.write(out);
        } finally {
            wb.close();
            wb.dispose();
        }
    }

    private static void writeInfo(Sheet sheet, ReportDocument doc, Styles st) {
        Row title = sheet.createRow(0);
        Cell c = title.createCell(0);
        c.setCellValue(doc.title());
        c.setCellStyle(st.title);
        int r = 2;
        for (ReportDocument.Meta m : doc.meta()) {
            Row row = sheet.createRow(r++);
            Cell label = row.createCell(0);
            label.setCellValue(m.label());
            label.setCellStyle(st.bold);
            row.createCell(1).setCellValue(m.value() == null ? "" : m.value());
        }
        sheet.setColumnWidth(0, 32 * 256);
        sheet.setColumnWidth(1, 70 * 256);
    }

    private static void writeTable(SXSSFSheet sheet, Table t, Styles st) {
        List<Column> cols = t.columns();
        sheet.trackAllColumnsForAutoSizing();
        Row header = sheet.createRow(0);
        for (int i = 0; i < cols.size(); i++) {
            Cell c = header.createCell(i);
            c.setCellValue(cols.get(i).header());
            c.setCellStyle(st.header);
        }
        int r = 1;
        for (List<Object> values : t.rows()) {
            Row row = sheet.createRow(r++);
            for (int i = 0; i < cols.size(); i++) {
                write(row.createCell(i), values.get(i), cols.get(i).kind(), st);
            }
        }
        sheet.createFreezePane(0, 1);
        if (!cols.isEmpty()) {
            sheet.setAutoFilter(new CellRangeAddress(0, Math.max(0, r - 1), 0, cols.size() - 1));
        }
        for (int i = 0; i < cols.size(); i++) {
            sheet.autoSizeColumn(i);
            int w = Math.max(sheet.getColumnWidth(i) + 512, (cols.get(i).header().length() + 4) * 256);
            sheet.setColumnWidth(i, Math.min(w, MAX_COL_WIDTH));
        }
    }

    static void write(Cell cell, Object v, Kind kind, Styles st) {
        if (v == null) {
            cell.setBlank();
            return;
        }
        switch (v) {
            case BigDecimal b -> {
                cell.setCellValue(b.doubleValue());
                cell.setCellStyle(st.number.get(kind == Kind.DECIMAL ? Kind.DECIMAL : Kind.MONEY));
            }
            case Number n -> {
                cell.setCellValue(n.doubleValue());
                cell.setCellStyle(st.number.get(kind == Kind.MONEY || kind == Kind.DECIMAL ? kind : Kind.INT));
            }
            case LocalDateTime dt -> {
                cell.setCellValue(dt);
                cell.setCellStyle(st.number.get(Kind.DATETIME));
            }
            case LocalDate d -> {
                cell.setCellValue(d);
                cell.setCellStyle(st.number.get(Kind.DATE));
            }
            case Boolean b -> cell.setCellValue(b ? "Có" : "Không");
            // setCellValue(String) luôn là chuỗi, không thành công thức → không bị chèn công thức (=HYPERLINK…)
            default -> cell.setCellValue(v.toString());
        }
    }

    /** Tên sheet Excel: ≤ 31 ký tự, không chứa []:*?/\ và không trùng. */
    static String sheetName(String name, Set<String> used) {
        String base = WorkbookUtil.createSafeSheetName(name == null || name.isBlank() ? "Sheet" : name, '_');
        String candidate = base;
        int n = 2;
        while (!used.add(candidate.toLowerCase())) {
            String suffix = " (" + n++ + ")";
            candidate = base.substring(0, Math.min(base.length(), 31 - suffix.length())) + suffix;
        }
        return candidate;
    }

    static final class Styles {
        final CellStyle title;
        final CellStyle bold;
        final CellStyle header;
        final Map<Kind, CellStyle> number = new EnumMap<>(Kind.class);

        Styles(SXSSFWorkbook wb) {
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 14);
            title = wb.createCellStyle();
            title.setFont(big);
            Font b = wb.createFont();
            b.setBold(true);
            bold = wb.createCellStyle();
            bold.setFont(b);
            header = wb.createCellStyle();
            header.setFont(b);
            header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setBorderBottom(BorderStyle.THIN);
            header.setWrapText(true);
            var fmt = wb.createDataFormat();
            number.put(Kind.INT, style(wb, fmt.getFormat("#,##0")));
            number.put(Kind.MONEY, style(wb, fmt.getFormat("#,##0")));
            number.put(Kind.DECIMAL, style(wb, fmt.getFormat("#,##0.00")));
            number.put(Kind.DATE, style(wb, fmt.getFormat("dd/mm/yyyy")));
            number.put(Kind.DATETIME, style(wb, fmt.getFormat("dd/mm/yyyy hh:mm")));
        }

        private static CellStyle style(SXSSFWorkbook wb, short format) {
            CellStyle s = wb.createCellStyle();
            s.setDataFormat(format);
            return s;
        }
    }
}
