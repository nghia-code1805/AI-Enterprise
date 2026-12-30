package vn.mep.finance.internal.receipt;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.events.CustomerPaymentReceived;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Cổng "Đã ghi sổ" của phiếu thu (ADR 0033): bộ hạch toán gọi trong cùng transaction ghi bút toán FIN-RCV. Khóa phiếu
 * ({@code FOR UPDATE}), đặt {@code APPROVED → POSTED}; phiếu đã {@code POSTED} thì bỏ qua. Không đòi quyền: bộ hạch toán đã kiểm.
 */
@Component
class ReceiptPostingTarget implements DocumentPostingTarget {

    private final ReceiptRepository receipts;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;

    ReceiptPostingTarget(ReceiptRepository receipts, DocumentLifecycle lifecycle, PlatformApi platform) {
        this.receipts = receipts;
        this.lifecycle = lifecycle;
        this.platform = platform;
    }

    @Override
    public String documentType() {
        return CustomerPaymentReceived.DOCUMENT_TYPE;
    }

    @Override
    @Transactional
    public void markPosted(UUID documentId) {
        Receipt receipt = receipts.findForUpdate(documentId)
                .orElseThrow(() -> new IllegalStateException("Không có phiếu thu " + documentId + " để đặt POSTED."));
        if (receipt.getStatus() == DocumentStatus.POSTED) {
            return;
        }
        lifecycle.markPosted(receipt);
        receipts.saveAndFlush(receipt);
        platform.notifyChange(ReceiptService.TOPIC, documentId);
    }
}
