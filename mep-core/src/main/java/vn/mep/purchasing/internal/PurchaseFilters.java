package vn.mep.purchasing.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Điều kiện lọc chung của các danh sách chứng từ mua hàng. */
public final class PurchaseFilters {

    private PurchaseFilters() {}

    /**
     * Chứng từ có ngày trong {@code [from, to]}.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi khoảng ngày ngược
     */
    public static <T> Specification<T> dated(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return (root, query, cb) -> cb.between(root.get("docDate"), from, to);
    }
}
