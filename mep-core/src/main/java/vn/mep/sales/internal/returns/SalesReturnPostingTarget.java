package vn.mep.sales.internal.returns;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.sales.events.SalesReturned;

/**
 * Cổng "Đã ghi sổ" của chứng từ trả lại (ADR 0033): bộ hạch toán gọi trong cùng transaction ghi bút toán SAL-RET. Khóa chứng từ, đặt
 * {@code APPROVED → POSTED}; đã {@code POSTED} thì bỏ qua. Không đòi quyền: bộ hạch toán đã kiểm.
 */
@Component
class SalesReturnPostingTarget implements DocumentPostingTarget {

    private final SalesReturnRepository returns;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;

    SalesReturnPostingTarget(SalesReturnRepository returns, DocumentLifecycle lifecycle, PlatformApi platform) {
        this.returns = returns;
        this.lifecycle = lifecycle;
        this.platform = platform;
    }

    @Override
    public String documentType() {
        return SalesReturned.DOCUMENT_TYPE;
    }

    @Override
    @Transactional
    public void markPosted(UUID documentId) {
        SalesReturn salesReturn = returns.findForUpdate(documentId)
                .orElseThrow(
                        () -> new IllegalStateException("Không có chứng từ trả lại " + documentId + " để đặt POSTED."));
        if (salesReturn.getStatus() == DocumentStatus.POSTED) {
            return;
        }
        salesReturn.sortedLines();
        lifecycle.markPosted(salesReturn);
        returns.saveAndFlush(salesReturn);
        platform.notifyChange(SalesReturnService.TOPIC, documentId);
    }
}
