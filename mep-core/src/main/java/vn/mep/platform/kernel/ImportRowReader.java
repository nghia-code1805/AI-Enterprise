package vn.mep.platform.kernel;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Đọc và kiểm ô của một dòng tệp nhập, gom lỗi theo cột (ADR 0030), cho các {@link ImportTarget} của module nghiệp vụ. Hàm đọc trả giá
 * trị đã chuẩn hóa, hoặc {@code null} kèm lỗi khi ô sai; người gọi kiểm {@link #ok()} trước khi dùng dòng.
 */
public final class ImportRowReader {

    private final ImportRecord record;
    private final List<ImportIssue> issues = new ArrayList<>();

    public ImportRowReader(ImportRecord record) {
        this.record = record;
    }

    public int rowNo() {
        return record.rowNo();
    }

    public boolean ok() {
        return issues.isEmpty();
    }

    public List<ImportIssue> issues() {
        return List.copyOf(issues);
    }

    public void issue(String column, String message) {
        issues.add(new ImportIssue(record.rowNo(), column, message));
    }

    /** Chuỗi bắt buộc, tối đa {@code max} ký tự. */
    public @Nullable String text(String column, int max) {
        String value = record.get(column);
        if (value == null) {
            issue(column, "bắt buộc nhập");
            return null;
        }
        return checked(column, value, max);
    }

    /** Chuỗi tùy chọn: trống thì {@code null}. */
    public @Nullable String optionalText(String column, int max) {
        String value = record.get(column);
        return value == null ? null : checked(column, value, max);
    }

    private @Nullable String checked(String column, String value, int max) {
        String stripped = value.strip();
        if (stripped.length() > max) {
            issue(column, "tối đa " + max + " ký tự");
            return null;
        }
        return stripped;
    }

    /** Số tiền VND nguyên không âm; trống là lỗi khi {@code required}, còn lại {@code null}. */
    public @Nullable BigDecimal vnd(String column, boolean required) {
        BigDecimal value =
                decimal(column, required, 0, "phải là số VND nguyên không âm, không có dấu phân cách hàng nghìn");
        return value == null ? null : value.setScale(0);
    }

    /** Số lượng lớn hơn 0, tối đa bốn chữ số lẻ; bắt buộc. */
    public @Nullable BigDecimal quantity(String column) {
        String message = "phải là số lớn hơn 0, tối đa bốn chữ số lẻ, dấu thập phân là dấu chấm";
        BigDecimal value = decimal(column, true, Amounts.QUANTITY_SCALE, message);
        if (value != null && value.signum() == 0) {
            issue(column, message);
            return null;
        }
        return value;
    }

    /** Đơn giá không âm, tối đa bốn chữ số lẻ; bắt buộc. */
    public @Nullable BigDecimal unitPrice(String column) {
        return decimal(
                column,
                true,
                Amounts.UNIT_PRICE_SCALE,
                "phải là số không âm, tối đa bốn chữ số lẻ, dấu thập phân là dấu chấm");
    }

    /** Số không âm có tối đa {@code maxScale} chữ số lẻ; {@code null} khi trống (lỗi nếu {@code required}) hoặc sai. */
    public @Nullable BigDecimal decimal(String column, boolean required, int maxScale, String message) {
        String value = record.get(column);
        if (value == null) {
            if (required) {
                issue(column, "bắt buộc nhập");
            }
            return null;
        }
        try {
            BigDecimal parsed = new BigDecimal(value.strip());
            // 15 chữ số phần nguyên là trần của numeric(19,4); kiểm ở đây để dòng sai có lỗi riêng thay vì hỏng cả lô.
            if (parsed.signum() < 0
                    || parsed.stripTrailingZeros().scale() > maxScale
                    || parsed.precision() - parsed.scale() > 15) {
                issue(column, message);
                return null;
            }
            return parsed;
        } catch (NumberFormatException e) {
            issue(column, message);
            return null;
        }
    }

    /** Ngày dạng {@code yyyy-mm-dd}; ô ngày của Excel phải để dạng văn bản (ô ngày đọc thành số thứ tự ngày). */
    public @Nullable LocalDate date(String column, boolean required) {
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

    /** Nhớ khóa đã gặp ở dòng trước của cùng tệp (không phân biệt hoa thường). */
    public static final class SeenKeys {

        private final Map<String, Integer> firstRow = new HashMap<>();

        /** Số dòng đã có khóa này trước đó, hoặc {@code null} khi gặp lần đầu. */
        public @Nullable Integer record(String key, int rowNo) {
            return firstRow.putIfAbsent(key.toLowerCase(Locale.ROOT), rowNo);
        }
    }

    /** Tra mã có bộ nhớ đệm trong một lần kiểm; không có thì báo lỗi ở cột của mã. */
    public static final class CodeLookup<V> {

        private final Map<String, Optional<V>> cache = new HashMap<>();
        private final Function<String, Optional<V>> lookup;
        private final String what;

        /** @param what tên loại dữ liệu trong câu lỗi, ví dụ "mặt hàng" */
        public CodeLookup(String what, Function<String, Optional<V>> lookup) {
            this.what = what;
            this.lookup = lookup;
        }

        public @Nullable V find(String code, ImportRowReader row, String column) {
            Optional<V> found = cache.computeIfAbsent(code.toLowerCase(Locale.ROOT), key -> lookup.apply(code));
            if (found.isEmpty()) {
                row.issue(column, "không có " + what + " mã \"" + code + "\"");
                return null;
            }
            return found.get();
        }
    }
}
