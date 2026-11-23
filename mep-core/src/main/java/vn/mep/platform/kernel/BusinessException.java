package vn.mep.platform.kernel;

import java.util.List;
import java.util.Objects;

/**
 * Lỗi nghiệp vụ hoặc lỗi dữ liệu mà người dùng sửa được; tầng web đổi nó thành phản hồi {@code ProblemDetail}
 * (RFC 9457) có {@code code}, {@code status}, {@code title} lấy từ {@link ErrorCode}.
 * <p>
 * {@link #detail()} là câu tiếng Việt <b>hiển thị được cho người dùng</b> (ví dụ "Đơn hàng đã được duyệt, không
 * sửa được"): không đưa tên lớp, câu SQL hay thông điệp gốc của ngoại lệ khác vào đó. {@link #getMessage()} chỉ dùng
 * để ghi log, dạng {@code <mã>: <detail>}.
 */
public class BusinessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode errorCode;
    private final String detail;
    private final List<FieldViolation> violations;

    /** Lỗi không gắn field nào. */
    public BusinessException(ErrorCode errorCode, String detail) {
        this(errorCode, detail, List.of());
    }

    /**
     * Lỗi kèm danh sách lỗi theo field; danh sách được sao chép thành bản bất biến, sửa danh sách gốc sau đó không
     * ảnh hưởng ngoại lệ.
     */
    public BusinessException(ErrorCode errorCode, String detail, List<FieldViolation> violations) {
        super(Objects.requireNonNull(errorCode, "errorCode").code() + ": " + Objects.requireNonNull(detail, "detail"));
        this.errorCode = errorCode;
        this.detail = detail;
        this.violations = List.copyOf(violations);
    }

    /** Mã lỗi ổn định; giao diện rẽ nhánh theo {@link ErrorCode#code()}. */
    public ErrorCode errorCode() {
        return errorCode;
    }

    /** Câu tiếng Việt hiển thị được cho người dùng. */
    public String detail() {
        return detail;
    }

    /** Lỗi theo field (bất biến); rỗng khi lỗi không gắn field nào. */
    public List<FieldViolation> violations() {
        return violations;
    }
}
