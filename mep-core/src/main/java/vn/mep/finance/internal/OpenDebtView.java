package vn.mep.finance.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.finance.internal.PartnerDebts.Debt;

/**
 * Một khoản công nợ để chọn khi lập phiếu thu, phiếu chi. {@code settleDocType}, {@code settleDocId} chép nguyên vào dòng của phiếu; {@code heldAmount}
 * là phần phiếu khác đang giữ, {@code availableAmount} là số còn đóng được.
 */
public record OpenDebtView(
        String settleDocType,
        UUID settleDocId,
        String sourceDocType,
        UUID sourceDocId,
        @Nullable String docNo,
        LocalDate docDate,
        @Nullable LocalDate dueDate,
        BigDecimal openAmount,
        BigDecimal heldAmount,
        BigDecimal availableAmount) {

    public static List<OpenDebtView> of(List<Debt> debts) {
        return debts.stream()
                .map(debt -> new OpenDebtView(
                        debt.settleDocType(),
                        debt.settleDocId(),
                        debt.sourceDocType(),
                        debt.sourceDocId(),
                        debt.docNo(),
                        debt.docDate(),
                        debt.dueDate(),
                        debt.openAmount(),
                        debt.heldAmount(),
                        debt.availableAmount()))
                .toList();
    }
}
