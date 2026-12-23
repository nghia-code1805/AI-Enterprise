package vn.mep.sales.internal.invoice;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Hóa đơn đã phát hành cho chứng từ lập từ nó (hàng trả lại, giảm giá). */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class IssuedInvoices {

    private final SalesInvoiceRepository invoices;

    IssuedInvoices(SalesInvoiceRepository invoices) {
        this.invoices = invoices;
    }

    /** Hóa đơn đã phát hành; rỗng khi không có hoặc chưa phát hành. */
    public Optional<SalesInvoice> find(UUID id) {
        return invoices.findById(id).filter(invoice -> invoice.getEinvoiceStatus() == EInvoiceStatus.ISSUED);
    }

    /** Khóa hóa đơn {@code FOR UPDATE}: hai chứng từ trả lại của cùng hóa đơn xếp hàng ở đây khi duyệt. */
    public void lock(UUID id) {
        invoices.findForUpdate(id);
    }
}
