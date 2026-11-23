package vn.mep.platform.kernel;

import java.util.Objects;

/**
 * Một lỗi gắn với một field của dữ liệu gửi lên; đi vào mảng {@code errors[]} của thân lỗi để giao diện tô đúng ô nhập.
 *
 * @param field   đường dẫn field trong dữ liệu gửi lên (ví dụ {@code lines[0].quantity}); không null
 * @param message câu tiếng Việt hiển thị được cho người dùng; không null
 */
public record FieldViolation(String field, String message) {

    public FieldViolation {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(message, "message");
    }
}
