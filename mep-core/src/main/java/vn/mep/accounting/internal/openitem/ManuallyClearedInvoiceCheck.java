package vn.mep.accounting.internal.openitem;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.ManualClearings;
import vn.mep.sales.SalesInvoiceReplacementCheck;
import vn.mep.sales.events.SalesInvoiceIssued;

/** Hóa đơn bán đang được khớp tay hoặc bù trừ thì chưa thay thế được (ADR 0069): hệ thống không tự gỡ lần khớp do người làm. */
@Component
class ManuallyClearedInvoiceCheck implements SalesInvoiceReplacementCheck {

    private final ManualClearings clearings;

    ManuallyClearedInvoiceCheck(ManualClearings clearings) {
        this.clearings = clearings;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> problemsOf(UUID invoiceId) {
        return clearings.activeOf(SalesInvoiceIssued.DOCUMENT_TYPE, invoiceId).isEmpty()
                ? List.of()
                : List.of("Công nợ của hóa đơn đang được khớp tay hoặc bù trừ; hủy lần khớp hoặc đảo chứng từ bù trừ"
                        + " trước.");
    }
}
