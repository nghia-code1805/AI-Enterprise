package vn.mep.finance.internal.payment;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Cổng "Đã ghi sổ" của phiếu chi (ADR 0033): bộ hạch toán gọi trong cùng transaction ghi bút toán FIN-PAY. Khóa phiếu
 * ({@code FOR UPDATE}), đặt {@code APPROVED → POSTED}; phiếu đã {@code POSTED} thì bỏ qua. Không đòi quyền: bộ hạch toán đã kiểm.
 */
@Component
class PaymentPostingTarget implements DocumentPostingTarget {

    private final PaymentRepository payments;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;

    PaymentPostingTarget(PaymentRepository payments, DocumentLifecycle lifecycle, PlatformApi platform) {
        this.payments = payments;
        this.lifecycle = lifecycle;
        this.platform = platform;
    }

    @Override
    public String documentType() {
        return SupplierPaymentMade.DOCUMENT_TYPE;
    }

    @Override
    @Transactional
    public void markPosted(UUID documentId) {
        Payment payment = payments.findForUpdate(documentId)
                .orElseThrow(() -> new IllegalStateException("Không có phiếu chi " + documentId + " để đặt POSTED."));
        if (payment.getStatus() == DocumentStatus.POSTED) {
            return;
        }
        lifecycle.markPosted(payment);
        payments.saveAndFlush(payment);
        platform.notifyChange(PaymentService.TOPIC, documentId);
    }
}
