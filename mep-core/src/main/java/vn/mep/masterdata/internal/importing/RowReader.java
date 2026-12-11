package vn.mep.masterdata.internal.importing;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;

/**
 * Đọc và kiểm giá trị các ô của một dòng nhập, gom lỗi theo cột (ADR 0030). Mỗi hàm đọc trả giá trị đã chuẩn hóa hoặc {@code null}
 * (kèm lỗi nếu bắt buộc hoặc sai định dạng); người gọi kiểm {@link #ok()} trước khi dùng các giá trị trả về.
 */
final class RowReader {

    private final ImportRecord record;
    private final List<ImportIssue> issues = new ArrayList<>();

    RowReader(ImportRecord record) {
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

    /** Chuỗi bắt buộc, tối đa {@code max} ký tự, khớp {@code pattern} nếu có. */
    @Nullable
    String text(String column, int max, @Nullable Pattern pattern, String patternHint) {
        String value = record.get(column);
        if (value == null) {
            issue(column, "bắt buộc nhập");
            return null;
        }
        return checked(column, value, max, pattern, patternHint);
    }

    /** Chuỗi tùy chọn: trống thì {@code null}. */
    @Nullable
    String optionalText(String column, int max, @Nullable Pattern pattern, String patternHint) {
        String value = record.get(column);
        return value == null ? null : checked(column, value, max, pattern, patternHint);
    }

    private @Nullable String checked(String column, String value, int max, @Nullable Pattern pattern, String hint) {
        if (value.length() > max) {
            issue(column, "tối đa " + max + " ký tự");
            return null;
        }
        if (pattern != null && !pattern.matcher(value).matches()) {
            issue(column, hint);
            return null;
        }
        return value;
    }

    /** Số nguyên trong {@code [min, max]}; trống thì {@code defaultValue} (hoặc lỗi nếu {@code defaultValue} là {@code null}). */
    @Nullable
    Integer integer(String column, int min, int max, @Nullable Integer defaultValue) {
        String value = record.get(column);
        if (value == null) {
            if (defaultValue == null) {
                issue(column, "bắt buộc nhập");
            }
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < min || parsed > max) {
                issue(column, "phải từ " + min + " đến " + max);
                return null;
            }
            return parsed;
        } catch (NumberFormatException e) {
            issue(column, "phải là số nguyên từ " + min + " đến " + max);
            return null;
        }
    }

    /** Số nguyên tùy chọn (trống thì {@code null}, không phải lỗi). */
    @Nullable
    Integer optionalInteger(String column, int min, int max) {
        if (record.get(column) == null) {
            return null;
        }
        return integer(column, min, max, null);
    }

    /** Giá trị liệt kê theo tên (không phân biệt hoa thường); trống thì {@code defaultValue} (hoặc lỗi nếu {@code null}). */
    <E extends Enum<E>> @Nullable E enumValue(String column, Class<E> type, @Nullable E defaultValue) {
        String value = record.get(column);
        if (value == null) {
            if (defaultValue == null) {
                issue(column, "bắt buộc nhập, một trong: " + names(type));
            }
            return defaultValue;
        }
        String wanted = value.strip().toUpperCase(Locale.ROOT);
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(wanted)) {
                return constant;
            }
        }
        issue(column, "phải là một trong: " + names(type));
        return null;
    }

    /** Giá trị liệt kê tùy chọn: trống thì {@code null} (không phải lỗi). */
    <E extends Enum<E>> @Nullable E optionalEnum(String column, Class<E> type) {
        return record.get(column) == null ? null : enumValue(column, type, null);
    }

    /** Giá trị có/không: {@code yes/no}, {@code true/false}, {@code có/không}, {@code 1/0}; trống thì {@code defaultValue}. */
    boolean bool(String column, boolean defaultValue) {
        String value = record.get(column);
        if (value == null) {
            return defaultValue;
        }
        switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "yes", "y", "true", "1", "có", "co":
                return true;
            case "no", "n", "false", "0", "không", "khong":
                return false;
            default:
                issue(column, "phải là yes hoặc no (cũng nhận true/false, có/không, 1/0)");
                return defaultValue;
        }
    }

    private static <E extends Enum<E>> String names(Class<E> type) {
        List<String> names = new ArrayList<>();
        for (E constant : type.getEnumConstants()) {
            names.add(constant.name());
        }
        return String.join(", ", names);
    }
}
