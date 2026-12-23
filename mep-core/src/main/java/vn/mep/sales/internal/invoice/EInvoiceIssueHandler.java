package vn.mep.sales.internal.invoice;

import jakarta.persistence.EntityManager;
import java.time.LocalDate;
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
import vn.mep.sales.events.SalesInvoiceIssued;
import vn.mep.sales.internal.SalesErrorCode;

/**
 * Áp kết quả phát hành hóa đơn điện tử vào hóa đơn bán (ADR 0049, mục 5): thành công thì ghi số, ngày, hạn thu, tệp XML và phát SAL-INV
 * cùng transaction; bị từ chối hoặc không gửi được thì {@code FAILED} kèm lỗi để người dùng gửi lại. Chỉ nhận kết quả của đúng việc
 * hóa đơn đang chờ. Kết quả thành công về sau khi hóa đơn đã {@code FAILED} vì không gửi được vẫn được nhận: gateway thật ra đã phát
 * hành.
 */
@Component
class EInvoiceIssueHandler implements IntegrationResultHandler<EInvoiceIssued> {

    static final String UNDELIVERED_MESSAGE =
            "Chưa gửi được tới cổng hóa đơn điện tử sau nhiều lần thử. Gửi lại khi cổng hoạt động trở lại.";

    private final SalesInvoiceRepository invoices;
    private final EInvoiceState state;
    private final PlatformApi platform;
    private final EntityManager entityManager;

    EInvoiceIssueHandler(
            SalesInvoiceRepository invoices, EInvoiceState state, PlatformApi platform, EntityManager entityManager) {
        this.invoices = invoices;
        this.state = state;
        this.platform = platform;
        this.entityManager = entityManager;
    }

    @Override
    public String jobType() {
        return IntegrationJobTypes.EINVOICE_ISSUE;
    }

    @Override
    public Class<EInvoiceIssued> dataType() {
        return EInvoiceIssued.class;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(Result<EInvoiceIssued> result) {
        UUID id = result.sourceDocId();
        SalesInvoice invoice =
                invoices.findForUpdate(id).orElseThrow(() -> new IllegalStateException("Không có hóa đơn bán " + id));
        if (invoice.getStatus() != DocumentStatus.APPROVED
                || invoice.getEinvoiceStatus() == EInvoiceStatus.ISSUED
                || !result.jobId().equals(invoice.getEinvoiceJobId())) {
            throw new BusinessException(
                    SalesErrorCode.EINVOICE_INVALID_STATE, "Hóa đơn không còn chờ kết quả phát hành của việc này.");
        }
        switch (result.outcome()) {
            case SUCCEEDED -> issued(invoice, result);
            case REJECTED -> state.failed(id, Objects.requireNonNullElse(result.error(), "Bị từ chối phát hành."));
            case UNDELIVERED -> state.failed(id, UNDELIVERED_MESSAGE);
        }
        platform.notifyChange(SalesInvoiceService.TOPIC, id);
    }

    private void issued(SalesInvoice invoice, Result<EInvoiceIssued> result) {
        UUID id = invoice.requireId();
        EInvoiceIssued issued = Objects.requireNonNull(result.data(), "data");
        LocalDate dueDate = issued.issuedOn().plusDays(invoice.getPaymentTermDays());
        state.issued(id, issued, dueDate);
        byte[] document = result.document();
        if (document != null) {
            state.storeDocument(id, document, Objects.requireNonNull(result.documentSha256(), "documentSha256"));
        }
        entityManager.refresh(invoice);
        platform.publish(
                SalesInvoiceIssued.EVENT_TYPE,
                SalesInvoiceService.TOPIC,
                id,
                new SalesInvoiceIssued(
                        SalesInvoiceIssued.DOCUMENT_TYPE,
                        id,
                        issued.series() + "-" + issued.number(),
                        issued.issuedOn(),
                        invoice.getOrgUnitId(),
                        invoice.getCustomerId(),
                        Objects.requireNonNull(invoice.getDocNo(), "docNo"),
                        dueDate,
                        invoice.getTotalAmount(),
                        invoice.getAmount(),
                        invoice.getVatAmount()));
    }
}
