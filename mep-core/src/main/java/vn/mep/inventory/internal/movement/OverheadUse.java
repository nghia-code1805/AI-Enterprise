package vn.mep.inventory.internal.movement;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Nơi chịu chi phí của một dòng xuất dùng chung (INV-OH, thiết kế GĐ 2 mục 4.7).
 *
 * @param expenseAccount           tài khoản Nợ: 627, 641, 642, hoặc 242 khi phân bổ nhiều kỳ
 * @param orgUnitId                đơn vị chịu chi phí
 * @param allocationMonths         số tháng phân bổ, chỉ khi qua 242
 * @param allocationStart          ngày đầu tháng phân bổ đầu tiên
 * @param allocationExpenseAccount tài khoản chi phí được phân bổ vào (627, 641, 642)
 */
public record OverheadUse(
        String expenseAccount,
        UUID orgUnitId,
        @Nullable Integer allocationMonths,
        @Nullable LocalDate allocationStart,
        @Nullable String allocationExpenseAccount) {

    /** Tài khoản chi phí chờ phân bổ. */
    static final String DEFERRED = "242";

    public OverheadUse {
        Objects.requireNonNull(expenseAccount, "expenseAccount");
        Objects.requireNonNull(orgUnitId, "orgUnitId");
        allocationStart = allocationStart == null ? null : allocationStart.withDayOfMonth(1);
    }

    /** Phân bổ nhiều kỳ qua 242. */
    boolean deferred() {
        return expenseAccount.startsWith(DEFERRED);
    }
}
