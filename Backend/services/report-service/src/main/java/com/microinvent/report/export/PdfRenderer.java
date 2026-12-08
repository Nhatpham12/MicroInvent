package com.microinvent.report.export;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.microinvent.report.export.ReportDocument.Column;
import com.microinvent.report.export.ReportDocument.Kind;
import com.microinvent.report.export.ReportDocument.Table;
import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Ghi {@link ReportDocument} ra PDF (OpenPDF), khổ A4 ngang, font DejaVu Sans nhúng sẵn để hiện đúng tiếng Việt.
 * Bảng quá {@code maxRows} dòng thì cắt và ghi chú dùng bản Excel (PDF để in / gửi, không để xử lý số liệu lớn).
 */
@Component
public class PdfRenderer {

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DMY_HM = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final Color HEADER_BG = new Color(0xE6, 0xE6, 0xE6);

    private final int maxRows;
    private volatile BaseFont regular;
    private volatile BaseFont bold;

    public PdfRenderer(@Value("${microinvent.export.pdf-max-rows:5000}") int maxRows) {
        this.maxRows = maxRows;
    }

    public void render(ReportDocument doc, OutputStream out) throws IOException {
        loadFonts();
        Font titleFont = new Font(bold, 14);
        Font h2 = new Font(bold, 11);
        Font metaLabel = new Font(bold, 9);
        Font metaValue = new Font(regular, 9);
        Font head = new Font(bold, 7.5f);
        Font cellFont = new Font(regular, 7.5f);
        Font note = new Font(regular, 8, Font.ITALIC, Color.DARK_GRAY);

        Document pdf = new Document(PageSize.A4.rotate(), 28, 28, 28, 36);
        try {
            PdfWriter writer = PdfWriter.getInstance(pdf, out);
            writer.setPageEvent(new Footer(new Font(regular, 7, Font.NORMAL, Color.GRAY), doc.title()));
            pdf.addTitle(doc.title());
            pdf.addCreator("MicroInvent report-service");
            pdf.open();
            pdf.add(new Paragraph(doc.title(), titleFont));
            PdfPTable meta = new PdfPTable(new float[] {1.2f, 4f});
            meta.setWidthPercentage(70);
            meta.setHorizontalAlignment(Element.ALIGN_LEFT);
            meta.setSpacingBefore(6);
            for (ReportDocument.Meta m : doc.meta()) {
                meta.addCell(plain(m.label(), metaLabel));
                meta.addCell(plain(m.value() == null ? "" : m.value(), metaValue));
            }
            pdf.add(meta);
            for (Table t : doc.tables()) {
                Paragraph p = new Paragraph(t.name(), h2);
                p.setSpacingBefore(12);
                p.setSpacingAfter(4);
                pdf.add(p);
                if (t.rows().isEmpty()) {
                    pdf.add(new Paragraph("Không có dữ liệu", note));
                    continue;
                }
                pdf.add(table(t, head, cellFont));
                if (t.rows().size() > maxRows) {
                    pdf.add(new Paragraph("Chỉ in " + maxRows + " / " + t.rows().size()
                            + " dòng đầu – xuất định dạng Excel để xem đủ.", note));
                }
            }
        } catch (DocumentException ex) {
            throw new IOException("Không tạo được PDF: " + ex.getMessage(), ex);
        } finally {
            if (pdf.isOpen()) {
                pdf.close();
            }
        }
    }

    private PdfPTable table(Table t, Font head, Font cellFont) {
        List<Column> cols = t.columns();
        PdfPTable table = new PdfPTable(cols.size());
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        table.setSplitLate(false);
        float[] widths = new float[cols.size()];
        for (int i = 0; i < cols.size(); i++) {
            widths[i] = switch (cols.get(i).kind()) {
                case TEXT -> 2.2f;
                case DATETIME -> 1.5f;
                case MONEY -> 1.4f;
                case DATE -> 1.1f;
                default -> 1f;
            };
            PdfPCell h = new PdfPCell(new Phrase(cols.get(i).header(), head));
            h.setBackgroundColor(HEADER_BG);
            h.setHorizontalAlignment(Element.ALIGN_CENTER);
            h.setVerticalAlignment(Element.ALIGN_MIDDLE);
            h.setPadding(3);
            table.addCell(h);
        }
        table.setWidths(widths);
        int n = 0;
        for (List<Object> row : t.rows()) {
            if (n++ >= maxRows) {
                break;
            }
            for (int i = 0; i < cols.size(); i++) {
                Object v = row.get(i);
                PdfPCell c = new PdfPCell(new Phrase(format(v, cols.get(i).kind()), cellFont));
                c.setPadding(2.5f);
                c.setHorizontalAlignment(v instanceof Number ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
                table.addCell(c);
            }
        }
        return table;
    }

    private static PdfPCell plain(String text, Font f) {
        PdfPCell c = new PdfPCell(new Phrase(text, f));
        c.setBorder(Rectangle.NO_BORDER);
        c.setPadding(2);
        return c;
    }

    /** Số kiểu Việt Nam: 1.234.567 và 12,5. */
    static String format(Object v, Kind kind) {
        if (v == null) {
            return "";
        }
        DecimalFormatSymbols sym = new DecimalFormatSymbols();
        sym.setGroupingSeparator('.');
        sym.setDecimalSeparator(',');
        return switch (v) {
            case BigDecimal b -> decimal(kind == Kind.DECIMAL ? "#,##0.##" : "#,##0", sym).format(b);
            case Double d -> decimal("#,##0.##", sym).format(d);
            case Float f -> decimal("#,##0.##", sym).format(f);
            case Number num -> decimal("#,##0", sym).format(num.longValue());
            case LocalDateTime dt -> dt.format(DMY_HM);
            case LocalDate d -> d.format(DMY);
            case Boolean b -> b ? "Có" : "Không";
            default -> v.toString();
        };
    }

    /** Làm tròn kiểu thông thường (0,5 → lên), không phải HALF_EVEN mặc định của DecimalFormat. */
    private static DecimalFormat decimal(String pattern, DecimalFormatSymbols sym) {
        DecimalFormat f = new DecimalFormat(pattern, sym);
        f.setRoundingMode(RoundingMode.HALF_UP);
        return f;
    }

    private void loadFonts() {
        if (regular == null) {
            synchronized (this) {
                if (regular == null) {
                    bold = font("fonts/DejaVuSans-Bold.ttf");
                    regular = font("fonts/DejaVuSans.ttf");
                }
            }
        }
    }

    private static BaseFont font(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            byte[] bytes = in.readAllBytes();
            return BaseFont.createFont(path, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, bytes, null);
        } catch (IOException ex) {
            throw new UncheckedIOException("Thiếu font " + path, ex);
        }
    }

    /** Chân trang: tên báo cáo + số trang. */
    private static final class Footer extends PdfPageEventHelper {
        private final Font font;
        private final String title;

        Footer(Font font, String title) {
            this.font = font;
            this.title = title;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte cb = writer.getDirectContent();
            float y = document.bottom() - 18;
            ColumnText.showTextAligned(cb, Element.ALIGN_LEFT, new Phrase(new Chunk(title, font)), document.left(),
                    y, 0);
            ColumnText.showTextAligned(cb, Element.ALIGN_RIGHT,
                    new Phrase(new Chunk("Trang " + writer.getPageNumber(), font)), document.right(), y, 0);
        }
    }
}
