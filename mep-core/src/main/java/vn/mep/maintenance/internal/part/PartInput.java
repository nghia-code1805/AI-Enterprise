package vn.mep.maintenance.internal.part;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một phụ tùng cần.
 *
 * @param quantity       theo đơn vị cơ sở của mặt hàng
 * @param expenseAccount tài khoản chi phí; trống thì gợi ý theo nhóm hàng lúc lập phiếu xuất
 */
public record PartInput(
        UUID itemId, BigDecimal quantity, @Nullable String expenseAccount) {}
