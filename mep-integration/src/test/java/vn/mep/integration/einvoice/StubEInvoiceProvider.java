package vn.mep.integration.einvoice;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import vn.mep.contracts.integration.EInvoiceIssueRequest;

/** Nhà cung cấp thử cho test không cần Docker: chỉ để gateway khởi động được, không phát hành gì. */
@Component
@ConditionalOnProperty(name = "mep.einvoice.provider", havingValue = "stub")
class StubEInvoiceProvider implements EInvoiceProvider {

    @Override
    public Outcome issue(UUID requestId, UUID tenantId, EInvoiceIssueRequest request) {
        throw new EInvoiceUnavailableException("Bản thử không phát hành");
    }
}
