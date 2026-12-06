package com.microinvent.inventory.service;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.microinvent.inventory.domain.StockTransfer;
import com.microinvent.inventory.domain.StockTransferItem;
import com.microinvent.inventory.domain.TransferDiscrepancy;
import com.microinvent.inventory.domain.Warehouse;
import com.microinvent.inventory.repository.WarehouseRepository;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * In biên bản bàn giao chuyển kho nội bộ (API #59): kho nguồn → kho đích, thông tin vận chuyển, các dòng (SL gửi /
 * nhận / hỏng, serial), biên bản sai lệch, chữ ký 2 bên. Font Noto Sans nhúng vào file để hiện đúng tiếng Việt.
 */
@Service
@Transactional(readOnly = true)
public class TransferPdfService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Color HEADER_BG = new Color(235, 235, 235);

    private final TransferService transfers;
    private final WarehouseRepository warehouses;
    private final BaseFont regular;
    private final BaseFont bold;

    public TransferPdfService(TransferService transfers, WarehouseRepository warehouses) {
        this.transfers = transfers;
        this.warehouses = warehouses;
        this.regular = loadFont("fonts/NotoSans-Regular.ttf");
        this.bold = loadFont("fonts/NotoSans-Bold.ttf");
    }

    /** @return nội dung PDF và mã phiếu (đặt tên file) */
    public Pdf render(Integer id) {
        StockTransfer t = transfers.load(id);
        Warehouse from = warehouses.findById(t.getFromWarehouseId()).orElse(null);
        Warehouse to = warehouses.findById(t.getToWarehouseId()).orElse(null);
        return new Pdf(t.getCode(), write(t, from, to));
    }

    public record Pdf(String code, byte[] content) {
    }

    byte[] write(StockTransfer t, Warehouse from, Warehouse to) {
        Font title = new Font(bold, 16);
        Font h = new Font(bold, 9);
        Font n = new Font(regular, 9);
        Font small = new Font(regular, 8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        try {
            PdfWriter.getInstance(doc, out);
            doc.open();

            Paragraph ttl = new Paragraph("BIÊN BẢN BÀN GIAO CHUYỂN KHO NỘI BỘ", title);
            ttl.setAlignment(Element.ALIGN_CENTER);
            doc.add(ttl);
            Paragraph sub = new Paragraph("Số: " + t.getCode() + "    Trạng thái: " + statusName(t.getStatus()), n);
            sub.setAlignment(Element.ALIGN_CENTER);
            sub.setSpacingAfter(10);
            doc.add(sub);

            doc.add(new Paragraph("Kho xuất (bên giao): " + warehouseLine(from), n));
            doc.add(new Paragraph("Kho nhận (bên nhận): " + warehouseLine(to), n));
            doc.add(new Paragraph("Ngày lập: " + format(t.getCreatedAt() == null ? null : DATE_TIME.format(t.getCreatedAt()))
                    + "    Ngày xuất: " + format(t.getShippedAt() == null ? null : DATE_TIME.format(t.getShippedAt()))
                    + "    Dự kiến đến: " + format(t.getExpectedDate() == null ? null : DATE.format(t.getExpectedDate()))
                    + "    Ngày nhận: " + format(t.getReceivedAt() == null ? null : DATE_TIME.format(t.getReceivedAt())), n));
            if (t.getShippingMethod() != null || t.getTrackingNo() != null) {
                doc.add(new Paragraph("Vận chuyển: " + (t.getShippingMethod() == StockTransfer.ShippingMethod.CARRIER
                        ? "Đơn vị vận chuyển" : "Nội bộ")
                        + (t.getTrackingNo() == null ? "" : "    Mã vận đơn: " + t.getTrackingNo()), n));
            }
            if (t.getReason() != null) {
                doc.add(new Paragraph("Lý do: " + t.getReason(), n));
            }
            if (t.getNote() != null) {
                doc.add(new Paragraph("Ghi chú: " + t.getNote(), n));
            }

            PdfPTable table = new PdfPTable(new float[] {4, 11, 27, 7, 7, 7, 7, 30});
            table.setWidthPercentage(100);
            table.setSpacingBefore(10);
            header(table, h, "STT", "Mã SP", "Tên sản phẩm", "ĐVT", "SL gửi", "SL nhận", "Hỏng", "Serial / Tình trạng");
            int i = 1;
            for (StockTransferItem it : t.getItems()) {
                Map<String, Object> p = it.getProductSnapshot();
                table.addCell(cell(String.valueOf(i++), n, Element.ALIGN_CENTER));
                table.addCell(cell(val(p, "code"), n, Element.ALIGN_LEFT));
                table.addCell(cell(val(p, "name"), n, Element.ALIGN_LEFT));
                table.addCell(cell(val(p, "unit"), n, Element.ALIGN_CENTER));
                table.addCell(cell(String.valueOf(it.getQtySent()), n, Element.ALIGN_RIGHT));
                table.addCell(cell(it.getQtyReceived() == null ? "" : String.valueOf(it.getQtyReceived()), n,
                        Element.ALIGN_RIGHT));
                table.addCell(cell(it.getQtyReceived() == null ? "" : String.valueOf(it.getQtyDamaged()), n,
                        Element.ALIGN_RIGHT));
                String detail = it.getSerialsSent() == null ? "" : String.join(", ", it.getSerialsSent());
                if (it.getSerialsDamaged() != null) {
                    detail += (detail.isEmpty() ? "" : "\n") + "Hỏng: " + String.join(", ", it.getSerialsDamaged());
                }
                if (it.getConditionNote() != null) {
                    detail += (detail.isEmpty() ? "" : "\n") + it.getConditionNote();
                }
                table.addCell(cell(detail, small, Element.ALIGN_LEFT));
            }
            doc.add(table);

            if (!t.getDiscrepancies().isEmpty()) {
                Paragraph dt = new Paragraph("Biên bản sai lệch", h);
                dt.setSpacingBefore(10);
                doc.add(dt);
                PdfPTable dtab = new PdfPTable(new float[] {4, 26, 12, 10, 18, 30});
                dtab.setWidthPercentage(100);
                dtab.setSpacingBefore(4);
                header(dtab, h, "STT", "Sản phẩm", "Loại", "Số lượng", "Xử lý", "Ghi chú");
                int k = 1;
                for (TransferDiscrepancy d : t.getDiscrepancies()) {
                    dtab.addCell(cell(String.valueOf(k++), n, Element.ALIGN_CENTER));
                    dtab.addCell(cell(val(d.getItem().getProductSnapshot(), "code") + " – "
                            + val(d.getItem().getProductSnapshot(), "name"), n, Element.ALIGN_LEFT));
                    dtab.addCell(cell(diffName(d.getDiffType()), n, Element.ALIGN_CENTER));
                    dtab.addCell(cell(String.valueOf(Math.abs(d.getQtyDiff())), n, Element.ALIGN_RIGHT));
                    dtab.addCell(cell(resolutionName(d.getResolution()), n, Element.ALIGN_CENTER));
                    dtab.addCell(cell(d.getNote(), small, Element.ALIGN_LEFT));
                }
                doc.add(dtab);
            }

            PdfPTable sign = new PdfPTable(4);
            sign.setWidthPercentage(100);
            sign.setSpacingBefore(24);
            for (String role : List.of("Người lập phiếu", "Thủ kho xuất", "Người vận chuyển", "Thủ kho nhận")) {
                PdfPCell cell = new PdfPCell(new Phrase(role + "\n(Ký, ghi rõ họ tên)\n\n\n\n", h));
                cell.setBorder(0);
                cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                sign.addCell(cell);
            }
            doc.add(sign);
            doc.close();
        } catch (DocumentException ex) {
            throw new IllegalStateException("Không tạo được PDF biên bản chuyển kho", ex);
        }
        return out.toByteArray();
    }

    private static void header(PdfPTable table, Font f, String... heads) {
        for (String head : heads) {
            PdfPCell cell = new PdfPCell(new Phrase(head, f));
            cell.setBackgroundColor(HEADER_BG);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            table.addCell(cell);
        }
    }

    private static PdfPCell cell(String text, Font f, int align) {
        PdfPCell c = new PdfPCell(new Phrase(text == null ? "" : text, f));
        c.setHorizontalAlignment(align);
        c.setPadding(3);
        return c;
    }

    private static String warehouseLine(Warehouse w) {
        if (w == null) {
            return "";
        }
        return w.getName() + " (" + w.getCode() + ") – " + w.getAddress()
                + (w.getPhone() == null ? "" : " · ĐT: " + w.getPhone());
    }

    private static String format(String s) {
        return s == null ? "—" : s;
    }

    static String statusName(StockTransfer.Status st) {
        return switch (st) {
            case DRAFT -> "Nháp";
            case PENDING -> "Chờ duyệt";
            case APPROVED -> "Đã duyệt";
            case IN_TRANSIT -> "Đang chuyển";
            case RECEIVED -> "Đã nhận";
            case DISCREPANCY -> "Có sai lệch";
            case COMPLETED -> "Hoàn tất";
            case CANCELLED -> "Đã hủy";
        };
    }

    private static String diffName(TransferDiscrepancy.Type type) {
        return switch (type) {
            case MISSING -> "Thiếu";
            case DAMAGED -> "Hỏng";
            case EXCESS -> "Thừa";
        };
    }

    private static String resolutionName(TransferDiscrepancy.Resolution r) {
        return switch (r) {
            case PENDING -> "Chưa xử lý";
            case RESEND -> "Gửi bổ sung";
            case LOSS -> "Ghi nhận mất / hỏng";
            case RETURN_TO_SOURCE -> "Hoàn về kho nguồn";
        };
    }

    private static String val(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    private static BaseFont loadFont(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return BaseFont.createFont(path, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, in.readAllBytes(), null);
        } catch (IOException | DocumentException ex) {
            throw new UncheckedIOException("Không đọc được font " + path,
                    ex instanceof IOException io ? io : new IOException(ex));
        }
    }
}
