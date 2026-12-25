package vn.mep.reporting.internal.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Tệp Excel của một báo cáo: tên, điều kiện lọc, mốc số liệu, người xuất, rồi bảng (thiết kế GĐ 5 mục 9). Số là ô số để tính tiếp được; ô
 * bị ẩn vì thiếu quyền ghi rõ bằng chữ, không ghi 0.
 *
 * @param fileName   tên tệp, không có phần mở rộng, chỉ chữ thường không dấu, số và gạch nối
 * @param conditions mỗi điều kiện lọc một dòng
 * @param rows       ô theo thứ tự cột: {@link String}, {@link BigDecimal}, {@link #HIDDEN} hoặc {@code null} (ô trống)
 * @param total      dòng tổng, cùng kiểu ô; {@code null} khi báo cáo không cộng được
 */
public record ReportWorkbook(
        String fileName,
        String title,
        List<String> conditions,
        Instant dataAsOf,
        String exportedBy,
        List<Column> columns,
        List<List<@Nullable Object>> rows,
        @Nullable List<@Nullable Object> total) {

    /** Ô mà người xuất không có quyền xem. */
    public static final Object HIDDEN = new Object();

    static final String HIDDEN_TEXT = "Không có quyền xem";

    private static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final DateTimeFormatter MOMENT =
            DateTimeFormatter.ofPattern("HH:mm:ss dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    /** @param format định dạng số của Excel; {@code null} với cột chữ */
    public record Column(String title, int width, @Nullable String format) {

        public static Column text(String title, int width) {
            return new Column(title, width, null);
        }

        public static Column money(String title) {
            return new Column(title, 18, "#,##0");
        }

        public static Column quantity(String title) {
            return new Column(title, 14, "#,##0.####");
        }

        public static Column percent(String title) {
            return new Column(title, 12, "0.00");
        }
    }

    public ResponseEntity<byte[]> toResponse() {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName + ".xlsx")
                                .build()
                                .toString())
                .contentType(MediaType.parseMediaType(CONTENT_TYPE))
                .body(write());
    }

    byte[] write() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Báo cáo");
            int row = 0;
            sheet.value(row, 0, title);
            sheet.style(row++, 0).bold().fontSize(13).set();
            for (String condition : conditions) {
                sheet.value(row++, 0, condition);
            }
            sheet.value(row++, 0, "Số liệu tới " + MOMENT.format(dataAsOf));
            sheet.value(row++, 0, "Người xuất: " + exportedBy);
            row++;
            for (int c = 0; c < columns.size(); c++) {
                sheet.width(c, columns.get(c).width());
                sheet.value(row, c, columns.get(c).title());
                sheet.style(row, c).bold().borderStyle("thin").wrapText(true).set();
            }
            row++;
            for (List<@Nullable Object> cells : rows) {
                writeRow(sheet, row++, cells, false);
            }
            if (total != null) {
                writeRow(sheet, row, total, true);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private void writeRow(Worksheet sheet, int row, List<@Nullable Object> cells, boolean bold) {
        for (int c = 0; c < columns.size(); c++) {
            Object cell = cells.get(c);
            String format = columns.get(c).format();
            if (cell instanceof BigDecimal number) {
                sheet.value(row, c, number);
            } else if (cell != null) {
                sheet.value(row, c, cell == HIDDEN ? HIDDEN_TEXT : cell.toString());
            }
            if (bold && format != null) {
                sheet.style(row, c).bold().format(format).set();
            } else if (bold) {
                sheet.style(row, c).bold().set();
            } else if (format != null) {
                sheet.style(row, c).format(format).set();
            }
        }
    }
}
