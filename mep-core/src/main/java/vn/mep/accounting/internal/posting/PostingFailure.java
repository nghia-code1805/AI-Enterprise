package vn.mep.accounting.internal.posting;

import java.util.Objects;
import vn.mep.platform.kernel.ErrorCode;

/**
 * Lỗi nghiệp vụ của một lần hạch toán (nội dung sự kiện sai, thiếu quy tắc…): bộ hạch toán ghi thành dòng {@code ERROR} của hàng
 * đợi, không phải lỗi HTTP. Chỉ ném và bắt trong gói này, không đi qua proxy transaction (ADR 0033).
 */
final class PostingFailure extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient ErrorCode errorCode;

    PostingFailure(ErrorCode errorCode, String detail) {
        super(detail, null, false, false);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    ErrorCode errorCode() {
        return errorCode;
    }

    String detail() {
        return String.valueOf(getMessage());
    }
}
