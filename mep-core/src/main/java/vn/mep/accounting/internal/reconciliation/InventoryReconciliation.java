package vn.mep.accounting.internal.reconciliation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Kết quả đối chiếu tồn kho với sổ cái ở cuối ngày {@code date}.
 *
 * @param matched       mọi tài khoản khớp (chênh lệch 0) xét trên cả doanh nghiệp
 * @param waitingEvents sự kiện kho bộ hạch toán chưa nhận (mọi ngày): còn thì chênh lệch có thể chỉ là tạm thời
 * @param errorEvents   sự kiện kho nằm ở hàng đợi lỗi hạch toán
 * @param ignoredEvents sự kiện kho kế toán đã bỏ qua
 * @param accounts      mỗi tài khoản tồn kho một dòng, kể cả khi hai bên bằng 0
 * @param workInProgress dở dang theo lệnh sản xuất: số dư 154 khác 0 của từng lệnh, không nằm trong phép so tồn kho
 */
public record InventoryReconciliation(
        LocalDate date,
        boolean matched,
        long waitingEvents,
        long errorEvents,
        long ignoredEvents,
        List<InventoryReconciliationAccount> accounts,
        List<InventoryReconciliationOrder> workInProgress) {

    /** Số dư 154 của một lệnh. */
    public record InventoryReconciliationOrder(UUID productionOrderId, String docNo, BigDecimal balance) {}

    /**
     * Một tài khoản cấp 1.
     *
     * @param stockValue    giá trị tồn theo sổ kho
     * @param ledgerBalance số dư Nợ theo sổ cái
     * @param difference    sổ kho trừ sổ cái
     * @param units         chia theo đơn vị; số dư đầu kỳ của sổ cái ghi ở đơn vị của chứng từ số dư đầu kỳ, còn tồn ở đơn vị của kho,
     *     nên hai đơn vị có thể lệch ngược nhau trong khi tài khoản vẫn khớp
     */
    public record InventoryReconciliationAccount(
            String accountCode,
            BigDecimal stockValue,
            BigDecimal ledgerBalance,
            BigDecimal difference,
            List<InventoryReconciliationUnit> units) {}

    public record InventoryReconciliationUnit(
            UUID orgUnitId, BigDecimal stockValue, BigDecimal ledgerBalance, BigDecimal difference) {}
}
