package vn.mep.sales.internal.invoice;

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
import vn.mep.sales.events.OtherIncomeInvoiced;
import vn.mep.sales.events.SalesInvoiceIssued;
import vn.mep.sales.events.SalesInvoiceReplaced;
import vn.mep.sales.internal.SalesErrorCode;

/**
 * Áp kết quả phát hành hóa đơn điện tử vào hóa đơn bán (ADR 0049, mục 5): thành công thì ghi số, ngày, hạn thu, tệp XML và phát SAL-INV
 * cùng transaction, hóa đơn thay thế thì phát thêm SAL-INV-REV của hóa đơn cũ (ADR 0069); bị từ chối hoặc không gửi được thì {@code FAILED} kèm lỗi để người dùng gửi lại. Chỉ nhận kết quả của đúng việc
 * hóa đơn đang chờ. Kết quả thành công về sau khi hóa đơn đã {@code FAILED} vì không gửi được vẫn được nhận: gateway thật ra đã phát
 * hành.
 */
@Component
public class EInvoiceIssueHandler implements IntegrationResultHandler<EInvoiceIssued> {

    public static final String UNDELIVERED_MESSAGE =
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
                || invoice.getCancelledAt() != null
                || !result.jobId().equals(invoice.getEinvoiceJobId())) {
            throw new BusinessException(
                    SalesErrorCode.EINVOICE_INVALID_STATE, "Hóa đơn không còn chờ kết quả phát hành của việc này.");
        }
        switch (result.outcome()) {
            case SUCCEEDED -> issued(invoice, result);
            case REJECTED ->
                state.failed(
                        EInvoiceState.Owner.INVOICE,
                        id,
                        Objects.requireNonNullElse(result.error(), "Bị từ chối phát hành."));
            case UNDELIVERED -> state.failed(EInvoiceState.Owner.INVOICE, id, UNDELIVERED_MESSAGE);
        }
        platform.notifyChange(SalesInvoiceService.TOPIC, id);
    }

    private void issued(SalesInvoice invoice, Result<EInvoiceIssued> result) {
        UUID id = invoice.requireId();
        EInvoiceIssued issued = Objects.requireNonNull(result.data(), "data");
        state.issued(EInvoiceState.Owner.INVOICE, id, issued, result.document(), result.documentSha256());
        entityManager.refresh(invoice);
        String docNo = issued.series() + "-" + issued.number();
        if (invoice.getKind() == InvoiceKind.GOODS) {
            platform.publish(
                    SalesInvoiceIssued.EVENT_TYPE,
                    SalesInvoiceService.TOPIC,
                    id,
                    new SalesInvoiceIssued(
                            SalesInvoiceIssued.DOCUMENT_TYPE,
                            id,
                            docNo,
                            issued.issuedOn(),
                            invoice.getOrgUnitId(),
                            invoice.getCustomerId(),
                            Objects.requireNonNull(invoice.getDocNo(), "docNo"),
                            Objects.requireNonNull(invoice.getDueDate(), "dueDate"),
                            invoice.getTotalAmount(),
                            invoice.getAmount(),
                            invoice.getVatAmount()));
        } else {
            platform.publish(
                    OtherIncomeInvoiced.EVENT_TYPE,
                    SalesInvoiceService.TOPIC,
                    id,
                    new OtherIncomeInvoiced(
                            SalesInvoiceIssued.DOCUMENT_TYPE,
                            id,
                            docNo,
                            issued.issuedOn(),
                            invoice.getOrgUnitId(),
                            invoice.getCustomerId(),
                            Objects.requireNonNull(invoice.getDocNo(), "docNo"),
                            Objects.requireNonNull(invoice.getDueDate(), "dueDate"),
                            invoice.getTotalAmount(),
                            invoice.sortedIncomeLines().stream()
                                    .map(line -> new OtherIncomeInvoiced.Line(
                                            line.getLineNo(),
                                            line.getDescription(),
                                            line.getAccountCode(),
                                            line.getAmount()))
                                    .toList(),
                            invoice.getVatAmount()));
        }
        UUID replaced = invoice.getReplacesId();
        if (replaced != null) {
            // Phát sau SAL-INV, SAL-OTH: đảo hóa đơn cũ mà hóa đơn mới chưa vào sổ thì mức dùng hạn mức bị hụt trong
            // lúc chờ.
            platform.publish(
                    SalesInvoiceReplaced.EVENT_TYPE,
                    SalesInvoiceService.TOPIC,
                    id,
                    new SalesInvoiceReplaced(
                            SalesInvoiceIssued.DOCUMENT_TYPE,
                            id,
                            docNo,
                            issued.issuedOn(),
                            invoice.getOrgUnitId(),
                            replaced,
                            true));
            platform.notifyChange(SalesInvoiceService.TOPIC, replaced);
        }
    }
}
