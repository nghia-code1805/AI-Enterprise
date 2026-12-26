package vn.mep.sales.internal.invoice;

import java.util.Objects;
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

    /**
     * Số hóa đơn thay thế chưa hủy của {@code id} (chuỗi rỗng khi nó chưa có số); có thì trả lại hàng phải lập trên hóa đơn đó (ADR 0069).
     * Gọi sau {@link #lock} để không lọt giữa lúc hóa đơn thay thế đang được lập.
     */
    public Optional<String> replacementOf(UUID id) {
        return invoices.findReplacementOf(id).map(invoice -> Objects.requireNonNullElse(invoice.getDocNo(), ""));
    }

    /** Khóa hóa đơn {@code FOR UPDATE}: hai chứng từ trả lại của cùng hóa đơn xếp hàng ở đây khi duyệt. */
    public void lock(UUID id) {
        invoices.findForUpdate(id);
    }
}
