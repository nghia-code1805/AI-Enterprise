package vn.mep.accounting.internal.asset;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.posting.PostingEnvelope;
import vn.mep.accounting.internal.posting.PostingFollowUp;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.purchasing.events.SupplierInvoiceReversed;

/**
 * Hủy thẻ tài sản cố định của hóa đơn mua bị đảo (FA-ACQ-REV, ADR 0068), cùng transaction với bút toán đảo. Khấu hao hoặc ghi giảm chen giữa lúc duyệt
 * và lúc hạch toán thì sự kiện vào hàng đợi lỗi.
 */
@Component
class CancelledAssetCards implements PostingFollowUp {

    private final FixedAssetRepository cards;
    private final AccountingLocks locks;
    private final PlatformApi platform;

    CancelledAssetCards(FixedAssetRepository cards, AccountingLocks locks, PlatformApi platform) {
        this.cards = cards;
        this.locks = locks;
        this.platform = platform;
    }

    @Override
    public String eventCode() {
        return SupplierInvoiceReversed.EVENT_CODE_ASSET;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BusinessException> problemsOf(PostingEnvelope envelope, JsonNode payload) {
        return locked(envelope).stream()
                .filter(card -> card.getStatus() == FixedAssetStatus.DISPOSED || card.isDepreciated())
                .findFirst()
                .map(
                        card -> new BusinessException(
                                AccountingErrorCode.REVERSAL_BLOCKED,
                                "Thẻ tài sản " + card.getCode()
                                        + " đã khấu hao hoặc ghi giảm sau khi duyệt phiếu đảo. Đảo chứng từ đó rồi hạch toán lại."));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(PostingEnvelope envelope, JsonNode payload, UUID entryId) {
        for (FixedAsset card : locked(envelope)) {
            card.cancel(envelope.docDate(), envelope.documentId());
            cards.saveAndFlush(card);
            platform.notifyChange(FixedAssetService.TOPIC, card.requireId());
        }
    }

    /** Thứ tự khóa của {@link AccountingLocks}: cây tài khoản (chia sẻ) trước khi khóa thẻ. */
    private List<FixedAsset> locked(PostingEnvelope envelope) {
        locks.shared(AccountingLocks.ACCOUNT_TREE);
        return cards.findBySourceForUpdate(
                envelope.documentType(), Objects.requireNonNull(envelope.reversedDocumentId(), "reversedDocumentId"));
    }
}
