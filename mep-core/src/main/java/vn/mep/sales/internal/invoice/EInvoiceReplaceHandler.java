package vn.mep.sales.internal.invoice;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.platform.kernel.IntegrationResultHandler;

/** Kết quả phát hành hóa đơn thay thế (ADR 0069): áp như hóa đơn thường, {@link EInvoiceIssueHandler} phát thêm SAL-INV-REV. */
@Component
class EInvoiceReplaceHandler implements IntegrationResultHandler<EInvoiceIssued> {

    private final EInvoiceIssueHandler issues;

    EInvoiceReplaceHandler(EInvoiceIssueHandler issues) {
        this.issues = issues;
    }

    @Override
    public String jobType() {
        return IntegrationJobTypes.EINVOICE_REPLACE;
    }

    @Override
    public Class<EInvoiceIssued> dataType() {
        return EInvoiceIssued.class;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(Result<EInvoiceIssued> result) {
        issues.apply(result);
    }
}
