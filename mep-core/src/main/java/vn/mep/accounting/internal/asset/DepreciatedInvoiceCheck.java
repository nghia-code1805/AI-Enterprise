package vn.mep.accounting.internal.asset;

import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.purchasing.SupplierInvoiceReversalCheck;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;

/** Hóa đơn mua tài sản đã khấu hao hoặc đã ghi giảm (ADR 0070) thì chưa đảo được (ADR 0068). Kiểm lần cuối dưới khóa thẻ ở {@link CancelledAssetCards}. */
@Component
class DepreciatedInvoiceCheck implements SupplierInvoiceReversalCheck {

    private final FixedAssetRepository cards;

    DepreciatedInvoiceCheck(FixedAssetRepository cards) {
        this.cards = cards;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> problemsOf(Invoice invoice) {
        return cards.findBySource(SupplierInvoiceRecorded.DOCUMENT_TYPE, invoice.id()).stream()
                .filter(card -> card.getStatus() == FixedAssetStatus.DISPOSED || card.isDepreciated())
                .map(card -> card.getStatus() == FixedAssetStatus.DISPOSED
                        ? "Thẻ tài sản " + card.getCode() + " đã ghi giảm; đảo chứng từ ghi giảm trước."
                        : "Thẻ tài sản " + card.getCode() + " đã khấu hao; đảo chứng từ khấu hao trước.")
                .toList();
    }
}
