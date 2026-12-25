package vn.mep.hr.events;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một dòng chi phí của sự kiện bảng lương; số tiền luôn dương.
 *
 * @param accountCode       tài khoản
 * @param orgUnitId         đơn vị chịu chi phí; trống ở dòng phải trả khác
 * @param productionOrderId lệnh sản xuất, chỉ có ở danh sách dòng theo lệnh
 */
public record PayrollCostLine(
        String accountCode,
        @Nullable UUID orgUnitId,
        @Nullable UUID productionOrderId,
        BigDecimal amount) {}
