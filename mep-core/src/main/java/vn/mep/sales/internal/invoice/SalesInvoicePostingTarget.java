package vn.mep.sales.internal.invoice;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.sales.events.SalesInvoiceIssued;

/**
 * Cổng "Đã ghi sổ" của hóa đơn bán (ADR 0033): bộ hạch toán gọi trong cùng transaction ghi bút toán SAL-INV. Khóa hóa đơn, đặt
 * {@code APPROVED → POSTED}; đã {@code POSTED} thì bỏ qua. Không đòi quyền: bộ hạch toán đã kiểm.
 */
@Component
class SalesInvoicePostingTarget implements DocumentPostingTarget {

    private final SalesInvoiceRepository invoices;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;

    SalesInvoicePostingTarget(SalesInvoiceRepository invoices, DocumentLifecycle lifecycle, PlatformApi platform) {
        this.invoices = invoices;
        this.lifecycle = lifecycle;
        this.platform = platform;
    }

    @Override
    public String documentType() {
        return SalesInvoiceIssued.DOCUMENT_TYPE;
    }

    @Override
    @Transactional
    public void markPosted(UUID documentId) {
        SalesInvoice invoice = invoices.findForUpdate(documentId)
                .orElseThrow(() -> new IllegalStateException("Không có hóa đơn bán " + documentId + " để đặt POSTED."));
        if (invoice.getStatus() == DocumentStatus.POSTED) {
            return;
        }
        invoice.sortedLines();
        invoice.sortedIncomeLines();
        lifecycle.markPosted(invoice);
        invoices.saveAndFlush(invoice);
        platform.notifyChange(SalesInvoiceService.TOPIC, documentId);
    }
}
