package vn.mep.accounting.internal.asset;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.posting.PostingEnvelope;
import vn.mep.accounting.internal.posting.PostingFollowUp;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.purchasing.events.FixedAssetPurchased;

/**
 * Thẻ tài sản cố định của hóa đơn mua tài sản (FA-ACQ, thiết kế GĐ 2 mục 5.3, D-17): mỗi dòng một thẻ, mã {@code <số hóa đơn>-<số dòng>},
 * tạo cùng transaction với bút toán. Khấu hao tháng (ACC-DEP) xử lý thẻ này như thẻ của chứng từ ghi tăng (ADR 0038).
 */
@Component
class PurchasedAssetCards implements PostingFollowUp {

    private final FixedAssetRepository cards;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;

    PurchasedAssetCards(FixedAssetRepository cards, GeneralLedger ledger, AccountingLocks locks, PlatformApi platform) {
        this.cards = cards;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
    }

    @Override
    public String eventCode() {
        return FixedAssetPurchased.EVENT_CODE;
    }

    /**
     * Tài khoản hao mòn và chi phí khấu hao phải hạch toán được (thẻ tạo ra mà không khấu hao được sẽ làm hỏng mọi chứng từ khấu hao về
     * sau, ADR 0038), và mã thẻ chưa dùng.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BusinessException> problemsOf(PostingEnvelope envelope, JsonNode payload) {
        List<FixedAsset.Content> planned;
        try {
            planned = cards(envelope, payload);
        } catch (RuntimeException e) {
            return Optional.of(new BusinessException(
                    AccountingErrorCode.POSTING_FIELD_INVALID,
                    "Dòng tài sản thiếu hoặc sai tài khoản, bộ phận sử dụng, thời gian sử dụng hay nguyên giá."));
        }
        for (FixedAsset.Content card : planned) {
            Optional<BusinessException> problem = ledger.problemsOf(
                    envelope.orgUnitId(),
                    envelope.docDate(),
                    List.of(
                            new LedgerLine(
                                    card.expenseAccount(),
                                    BigDecimal.ONE,
                                    BigDecimal.ZERO,
                                    null,
                                    null,
                                    null,
                                    card.orgUnitId()),
                            new LedgerLine(
                                    card.accumulatedAccount(),
                                    BigDecimal.ZERO,
                                    BigDecimal.ONE,
                                    null,
                                    null,
                                    null,
                                    null)));
            if (problem.isPresent()) {
                return problem;
            }
            if (cards.existsByCodeIgnoreCase(card.code())) {
                return Optional.of(new BusinessException(
                        AccountingErrorCode.ASSET_CODE_TAKEN, "Đã có thẻ tài sản cố định mã " + card.code() + "."));
            }
        }
        return Optional.empty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(PostingEnvelope envelope, JsonNode payload, UUID entryId) {
        for (FixedAsset.Content card : cards(envelope, payload)) {
            locks.exclusiveRecord(AssetAcquisitionService.codeLock(card.code()));
            FixedAsset saved = cards.saveAndFlush(new FixedAsset(card));
            platform.notifyChange(FixedAssetService.TOPIC, saved.requireId());
        }
    }

    private static List<FixedAsset.Content> cards(PostingEnvelope envelope, JsonNode payload) {
        List<FixedAsset.Content> found = new ArrayList<>();
        for (JsonNode line : payload.path("assetLines").values()) {
            found.add(new FixedAsset.Content(
                    envelope.docNo() + "-" + line.path("lineNo").asInt(),
                    line.path("assetName").asString(),
                    UUID.fromString(line.path("assetOrgUnitId").asString()),
                    line.path("assetAccountCode").asString(),
                    line.path("accumulatedAccountCode").asString(),
                    line.path("expenseAccountCode").asString(),
                    new BigDecimal(line.path("amount").asString()),
                    BigDecimal.ZERO,
                    line.path("usefulLifeMonths").asInt(),
                    LocalDate.parse(line.path("inServiceDate").asString()),
                    null,
                    new FixedAsset.Source(envelope.documentType(), envelope.documentId())));
        }
        return found;
    }
}
