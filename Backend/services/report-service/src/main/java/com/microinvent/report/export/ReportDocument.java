package com.microinvent.report.export;

import java.util.ArrayList;
import java.util.List;

/**
 * Báo cáo đã chuyển thành dạng bảng, độc lập định dạng file: tiêu đề, các dòng thông tin (bộ lọc, người xuất…) và
 * một hoặc nhiều bảng (mỗi bảng = 1 sheet Excel / 1 mục trong PDF).
 */
public record ReportDocument(String title, List<Meta> meta, List<Table> tables) {

    public record Meta(String label, String value) {
    }

    public enum Kind { TEXT, INT, MONEY, DECIMAL, DATE, DATETIME }

    public record Column(String header, Kind kind) {
    }

    public record Table(String name, List<Column> columns, List<List<Object>> rows) {
    }

    /** Dựng bảng theo từng cột; cột chữ mà mọi dòng đều trống có thể bỏ bằng {@link #dropEmptyText()}. */
    public static final class TableBuilder {

        private final String name;
        private final List<Column> columns = new ArrayList<>();
        private final List<List<Object>> rows = new ArrayList<>();

        public TableBuilder(String name) {
            this.name = name;
        }

        public TableBuilder col(String header, Kind kind) {
            columns.add(new Column(header, kind));
            return this;
        }

        public TableBuilder text(String header) {
            return col(header, Kind.TEXT);
        }

        public TableBuilder row(Object... values) {
            if (values.length != columns.size()) {
                throw new IllegalStateException("Bảng " + name + ": " + values.length + " giá trị cho "
                        + columns.size() + " cột");
            }
            List<Object> r = new ArrayList<>(values.length);
            for (Object v : values) {
                r.add(v);
            }
            rows.add(r);
            return this;
        }

        /** Bỏ cột chữ trống ở mọi dòng (vd báo cáo tồn gộp theo kho thì không có cột sản phẩm). */
        public TableBuilder dropEmptyText() {
            for (int c = columns.size() - 1; c >= 0; c--) {
                if (columns.get(c).kind() != Kind.TEXT || rows.isEmpty()) {
                    continue;
                }
                final int col = c;
                boolean empty = rows.stream().allMatch(r -> r.get(col) == null || r.get(col).toString().isBlank());
                if (empty) {
                    columns.remove(col);
                    rows.forEach(r -> r.remove(col));
                }
            }
            return this;
        }

        public Table build() {
            return new Table(name, List.copyOf(columns), rows.stream().map(r -> (List<Object>) new ArrayList<>(r))
                    .toList());
        }
    }
}
