package vn.mep.sales.internal.returns;

import jakarta.persistence.EntityManager;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.IntegrationResultHandler;
import vn.mep.sales.events.SalesReturned;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.invoice.EInvoiceIssueHandler;
import vn.mep.sales.internal.invoice.EInvoiceState;
import vn.mep.sales.internal.invoice.EInvoiceStatus;

/**
 * Áp kết quả phát hành hóa đơn điều chỉnh vào chứng từ trả lại (ADR 0049), cùng cách với hóa đơn bán: thành công thì ghi số, ngày, tệp
 * XML và phát SAL-RET cùng transaction; bị từ chối hoặc không gửi được thì {@code FAILED} để người dùng gửi lại.
 */
@Component
class EInvoiceAdjustHandler implements IntegrationResultHandler<EInvoiceIssued> {

    private final SalesReturnRepository returns;
    private final EInvoiceState state;
    private final PlatformApi platform;
    private final EntityManager entityManager;

    EInvoiceAdjustHandler(
            SalesReturnRepository returns, EInvoiceState state, PlatformApi platform, EntityManager entityManager) {
        this.returns = returns;
        this.state = state;
        this.platform = platform;
        this.entityManager = entityManager;
    }

    @Override
    public String jobType() {
        return IntegrationJobTypes.EINVOICE_ADJUST;
    }

    @Override
    public Class<EInvoiceIssued> dataType() {
        return EInvoiceIssued.class;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(Result<EInvoiceIssued> result) {
        UUID id = result.sourceDocId();
        SalesReturn salesReturn = returns.findForUpdate(id)
                .orElseThrow(() -> new IllegalStateException("Không có chứng từ trả lại " + id));
        if (salesReturn.getStatus() != DocumentStatus.APPROVED
                || salesReturn.getEinvoiceStatus() == EInvoiceStatus.ISSUED
                || salesReturn.getCancelledAt() != null
                || !result.jobId().equals(salesReturn.getEinvoiceJobId())) {
            throw new BusinessException(
                    SalesErrorCode.EINVOICE_INVALID_STATE, "Chứng từ không còn chờ kết quả phát hành của việc này.");
        }
        EInvoiceState.Owner owner = EInvoiceState.Owner.SALES_RETURN;
        switch (result.outcome()) {
            case SUCCEEDED -> {
                EInvoiceIssued issued = Objects.requireNonNull(result.data(), "data");
                state.issued(owner, id, issued, result.document(), result.documentSha256());
                entityManager.refresh(salesReturn);
                platform.publish(SalesReturned.EVENT_TYPE, SalesReturnService.TOPIC, id, event(salesReturn, issued));
            }
            case REJECTED ->
                state.failed(owner, id, Objects.requireNonNullElse(result.error(), "Bị từ chối phát hành."));
            case UNDELIVERED -> state.failed(owner, id, EInvoiceIssueHandler.UNDELIVERED_MESSAGE);
        }
        platform.notifyChange(SalesReturnService.TOPIC, id);
    }

    private static SalesReturned event(SalesReturn salesReturn, EInvoiceIssued issued) {
        return new SalesReturned(
                SalesReturned.DOCUMENT_TYPE,
                salesReturn.requireId(),
                issued.series() + "-" + issued.number(),
                issued.issuedOn(),
                salesReturn.getOrgUnitId(),
                salesReturn.getCustomerId(),
                salesReturn.getInvoiceId(),
                Objects.requireNonNull(salesReturn.getDocNo(), "docNo"),
                salesReturn.getAmount(),
                salesReturn.getVatAmount(),
                salesReturn.getTotalAmount());
    }
}
