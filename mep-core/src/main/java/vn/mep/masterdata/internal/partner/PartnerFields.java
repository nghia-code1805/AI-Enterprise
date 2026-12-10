package vn.mep.masterdata.internal.partner;

import java.util.List;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Hằng và kiểm tra dùng chung của khách hàng và nhà cung cấp. Khoảng giá trị kiểm ở đây (service) chứ không chỉ ở DTO của
 * controller, vì nhập danh mục hàng loạt (mục 11) sẽ gọi thẳng service, và {@code smallint} sẽ cắt im lặng số quá lớn.
 */
final class PartnerFields {

    static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._-]*$";
    static final String TAX_CODE_PATTERN = "^\\s*(\\d{10}(-\\d{3})?)?\\s*$";
    static final String TAX_CODE_MESSAGE = "phải gồm 10 chữ số, hoặc 10 chữ số, gạch ngang, 3 chữ số";

    private PartnerFields() {}

    static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** Số ngày của điều khoản thanh toán: 0 đến 365 (khớp ràng buộc ở database). */
    static void requirePaymentTermDays(int days) {
        if (days < 0 || days > 365) {
            throw invalid("paymentTermDays", "phải từ 0 đến 365 ngày");
        }
    }

    /** Đánh giá nhà cung cấp: 1 đến 5, hoặc chưa đánh giá. */
    static void requireRating(@Nullable Integer rating) {
        if (rating != null && (rating < 1 || rating > 5)) {
            throw invalid("rating", "phải từ 1 đến 5");
        }
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION, "Dữ liệu không hợp lệ", List.of(new FieldViolation(field, message)));
    }
}
