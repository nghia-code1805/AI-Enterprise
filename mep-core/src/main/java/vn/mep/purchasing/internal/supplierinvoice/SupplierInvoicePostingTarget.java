package vn.mep.purchasing.internal.supplierinvoice;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;

/**
 * Cổng "Đã ghi sổ" của hóa đơn mua vào (ADR 0033): bộ hạch toán gọi trong cùng transaction ghi bút toán PUR-INV, PUR-SVC,
 * FA-ACQ hoặc bút toán đảo của chúng. Khóa hóa đơn, đặt {@code APPROVED → POSTED}; đã {@code POSTED} thì bỏ qua. Không đòi quyền: bộ hạch toán đã kiểm.
 */
@Component
class SupplierInvoicePostingTarget implements DocumentPostingTarget {

    private final SupplierInvoiceRepository invoices;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;

    SupplierInvoicePostingTarget(
            SupplierInvoiceRepository invoices, DocumentLifecycle lifecycle, PlatformApi platform) {
        this.invoices = invoices;
        this.lifecycle = lifecycle;
        this.platform = platform;
    }

    @Override
    public String documentType() {
        return SupplierInvoiceRecorded.DOCUMENT_TYPE;
    }

    @Override
    @Transactional
    public void markPosted(UUID documentId) {
        SupplierInvoice invoice = invoices.findForUpdate(documentId)
                .orElseThrow(() -> new IllegalStateException("Không có hóa đơn mua " + documentId + " để đặt POSTED."));
        if (invoice.getStatus() == DocumentStatus.POSTED) {
            return;
        }
        invoice.sortedLines();
        lifecycle.markPosted(invoice);
        invoices.saveAndFlush(invoice);
        platform.notifyChange(SupplierInvoiceService.TOPIC, documentId);
    }
}
