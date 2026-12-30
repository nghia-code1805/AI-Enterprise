package vn.mep.sales.internal;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.FieldViolation;

/** Điều kiện lọc chung của các danh sách chứng từ bán hàng. */
public final class SalesFilters {

    private SalesFilters() {}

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

    /** Đơn vị trong phạm vi, không bao giờ rỗng để vế {@code in} của truy vấn viết tay luôn hợp lệ. */
    public static Set<UUID> unitsOf(DataScope scope) {
        Set<UUID> units = new HashSet<>(Set.of(new UUID(0, 0)));
        if (!scope.isAll()) {
            units.addAll(Objects.requireNonNull(scope.units()));
        }
        return units;
    }
}
