package vn.mep.hr.internal;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.ImportRowReader;

/** Đọc ô có tập giá trị cố định của các mẫu nhập nhân sự; thông báo lỗi không nhắc lại giá trị của ô. */
public final class ImportCells {

    private static final int MAX = 50;

    private ImportCells() {}

    /** Một giá trị của {@code type}, không phân biệt hoa thường; trống là lỗi khi {@code required}. */
    public static <E extends Enum<E>> @Nullable E choice(
            ImportRowReader row, String column, Class<E> type, boolean required) {
        String value = required ? row.text(column, MAX) : row.optionalText(column, MAX);
        if (value == null) {
            return null;
        }
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value.toUpperCase(Locale.ROOT))) {
                return constant;
            }
        }
        row.issue(column, "phải là một trong: " + names(type));
        return null;
    }

    /** {@code Y} hoặc {@code N}, bắt buộc. */
    public static @Nullable Boolean yesNo(ImportRowReader row, String column) {
        String value = row.text(column, MAX);
        if (value == null) {
            return null;
        }
        return switch (value.toUpperCase(Locale.ROOT)) {
            case "Y" -> Boolean.TRUE;
            case "N" -> Boolean.FALSE;
            default -> {
                row.issue(column, "phải là Y hoặc N");
                yield null;
            }
        };
    }

    /** Chuỗi tùy chọn khớp {@code pattern}. */
    public static @Nullable String matching(
            ImportRowReader row, String column, int max, String pattern, String message) {
        String value = row.optionalText(column, max);
        if (value != null && !value.matches(pattern)) {
            row.issue(column, message);
            return null;
        }
        return value;
    }

    /** Tên các giá trị, cách nhau bằng dấu phẩy, cho phần mô tả cột. */
    public static <E extends Enum<E>> String names(Class<E> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", "));
    }
}
