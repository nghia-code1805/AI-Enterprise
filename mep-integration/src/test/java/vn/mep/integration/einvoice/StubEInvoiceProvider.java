package vn.mep.integration.einvoice;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import vn.mep.contracts.integration.EInvoiceAdjustRequest;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.EInvoiceReplaceRequest;

/** Nhà cung cấp thử cho test không cần Docker: chỉ để gateway khởi động được, không phát hành gì. */
@Component
@ConditionalOnProperty(name = "mep.einvoice.provider", havingValue = "stub")
class StubEInvoiceProvider implements EInvoiceProvider {

    @Override
    public Outcome issue(UUID requestId, UUID tenantId, EInvoiceIssueRequest request) {
        throw new EInvoiceUnavailableException("Bản thử không phát hành");
    }

    @Override
    public Outcome adjust(UUID requestId, UUID tenantId, EInvoiceAdjustRequest request) {
        throw new EInvoiceUnavailableException("Bản thử không phát hành");
    }

    @Override
    public Outcome replace(UUID requestId, UUID tenantId, EInvoiceReplaceRequest request) {
        throw new EInvoiceUnavailableException("Bản thử không phát hành");
    }
}
