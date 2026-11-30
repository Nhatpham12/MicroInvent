package com.microinvent.report.export;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.util.Locale;

/** Định dạng file xuất. DOCX / XML có trong schema nhưng ngoài phạm vi đồ án → không nhận. */
public enum ExportFormat {
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PDF("pdf", "application/pdf");

    private final String extension;
    private final String contentType;

    ExportFormat(String extension, String contentType) {
        this.extension = extension;
        this.contentType = contentType;
    }

    public String extension() {
        return extension;
    }

    public String contentType() {
        return contentType;
    }

    public static ExportFormat parse(String value) {
        if (value != null) {
            String v = value.trim().toUpperCase(Locale.ROOT);
            if (v.equals("EXCEL")) {
                return XLSX;
            }
            for (ExportFormat f : values()) {
                if (f.name().equals(v)) {
                    return f;
                }
            }
        }
        throw new BusinessException(ErrorCode.VALIDATION_ERROR, "format phải là xlsx hoặc pdf");
    }
}
