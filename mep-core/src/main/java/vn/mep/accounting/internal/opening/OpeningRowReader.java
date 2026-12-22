package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;

/**
 * Đọc và kiểm ô của một dòng tệp số dư đầu kỳ, gom lỗi theo cột (ADR 0030, 0045). Bản riêng của accounting: bản của masterdata nằm
 * trong {@code internal} của nó. Hàm đọc trả giá trị đã chuẩn hóa hoặc {@code null} kèm lỗi; người gọi kiểm {@link #ok()}.
 */
final class OpeningRowReader {

    private static final int MAX_TEXT = 1000;

    private final ImportRecord record;
    private final List<ImportIssue> issues = new ArrayList<>();

    OpeningRowReader(ImportRecord record) {
        this.record = record;
    }

    int rowNo() {
        return record.rowNo();
    }

    boolean ok() {
        return issues.isEmpty();
    }

    List<ImportIssue> issues() {
        return issues;
    }

    void issue(String column, String message) {
        issues.add(new ImportIssue(record.rowNo(), column, message));
    }

    /** Chuỗi bắt buộc, tối đa {@code max} ký tự. */
    @Nullable
    String text(String column, int max) {
        String value = record.get(column);
        if (value == null) {
            issue(column, "bắt buộc nhập");
            return null;
        }
        return checked(column, value.strip(), max);
    }

    /** Chuỗi tùy chọn: trống thì {@code null}. */
    @Nullable
    String optionalText(String column, int max) {
        String value = record.get(column);
        return value == null ? null : checked(column, value.strip(), Math.min(max, MAX_TEXT));
    }

    private @Nullable String checked(String column, String value, int max) {
        if (value.length() > max) {
            issue(column, "tối đa " + max + " ký tự");
            return null;
        }
        return value;
    }

    /** Số tiền VND nguyên không âm; trống là 0. Không nhận dấu phân cách hàng nghìn. */
    @Nullable
    BigDecimal amount(String column) {
        String value = record.get(column);
        if (value == null) {
            return BigDecimal.ZERO;
        }
        try {
            BigDecimal parsed = new BigDecimal(value.strip());
            if (!OpeningRules.isVnd(parsed)) {
                issue(column, "phải là số VND nguyên không âm");
                return null;
            }
            return parsed.setScale(0);
        } catch (NumberFormatException e) {
            issue(column, "phải là số VND nguyên không âm, không có dấu phân cách hàng nghìn");
            return null;
        }
    }

    /** Số nguyên trong {@code [min, max]}, bắt buộc. */
    @Nullable
    Integer integer(String column, int min, int max) {
        String value = record.get(column);
        if (value == null) {
            issue(column, "bắt buộc nhập");
            return null;
        }
        try {
            int parsed = new BigDecimal(value.strip()).intValueExact();
            if (parsed < min || parsed > max) {
                issue(column, "phải từ " + min + " đến " + max);
                return null;
            }
            return parsed;
        } catch (NumberFormatException | ArithmeticException e) {
            issue(column, "phải là số nguyên từ " + min + " đến " + max);
            return null;
        }
    }

    /** Ngày dạng {@code yyyy-mm-dd}; ô ngày của Excel phải để dạng văn bản (ô ngày đọc thành số thứ tự ngày). */
    @Nullable
    LocalDate date(String column, boolean required) {
        String value = record.get(column);
        if (value == null) {
            if (required) {
                issue(column, "bắt buộc nhập");
            }
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            issue(column, "phải là ngày dạng yyyy-mm-dd (ô Excel để dạng văn bản)");
            return null;
        }
    }
}
