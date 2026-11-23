package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BusinessExceptionTest {

    @Test
    void keepsCodeDetailAndAnImmutableCopyOfViolations() {
        List<FieldViolation> source = new ArrayList<>();
        source.add(new FieldViolation("quantity", "Số lượng phải lớn hơn 0"));

        BusinessException exception =
                new BusinessException(CommonErrorCode.VALIDATION, "Dữ liệu không hợp lệ: 1 lỗi", source);
        source.add(new FieldViolation("price", "Đơn giá không được âm"));

        assertThat(exception.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
        assertThat(exception.detail()).isEqualTo("Dữ liệu không hợp lệ: 1 lỗi");
        assertThat(exception.violations()).containsExactly(new FieldViolation("quantity", "Số lượng phải lớn hơn 0"));
        assertThat(exception.getMessage()).startsWith("MEP-API-VALIDATION");
        assertThat(exception.getMessage()).isEqualTo("MEP-API-VALIDATION: Dữ liệu không hợp lệ: 1 lỗi");
        assertThatThrownBy(() -> exception.violations().add(new FieldViolation("x", "y")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void withoutViolationsTheListIsEmpty() {
        BusinessException exception = new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đơn hàng");

        assertThat(exception.violations()).isEmpty();
        assertThat(exception.errorCode().httpStatus()).isEqualTo(404);
        assertThat(exception.getMessage()).isEqualTo("MEP-API-NOT-FOUND: Không tìm thấy đơn hàng");
    }
}
