package vn.mep.accounting.internal.allocation;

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
import vn.mep.inventory.events.OverheadMaterialIssued;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;

/**
 * Thẻ chi phí chờ phân bổ của công cụ dụng cụ xuất dùng nhiều kỳ (INV-OH qua 242, thiết kế GĐ 2 mục 4.7, D-17): mỗi dòng qua 242 của phiếu
 * xuất một thẻ, mã {@code <số phiếu>-<số dòng>}, tạo cùng transaction với bút toán. Chứng từ phân bổ tháng (ACC-ALLOC) xử lý thẻ này như
 * mọi thẻ khác.
 */
@Component
class OverheadIssueCards implements PostingFollowUp {

    /** Một dòng qua 242 đọc từ nội dung sự kiện. */
    private record Card(
            String code,
            String name,
            UUID orgUnitId,
            String deferredAccount,
            String expenseAccount,
            BigDecimal amount,
            int months,
            LocalDate start) {}

    private final DeferredExpenseRepository cards;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;

    OverheadIssueCards(
            DeferredExpenseRepository cards, GeneralLedger ledger, AccountingLocks locks, PlatformApi platform) {
        this.cards = cards;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
    }

    @Override
    public String eventCode() {
        return OverheadMaterialIssued.EVENT_CODE;
    }

    /** Tài khoản chi phí sẽ phân bổ vào phải hạch toán được, và mã thẻ chưa dùng. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BusinessException> problemsOf(PostingEnvelope envelope, JsonNode payload) {
        List<Card> planned;
        try {
            planned = cards(envelope, payload);
        } catch (RuntimeException e) {
            return Optional.of(new BusinessException(
                    AccountingErrorCode.POSTING_FIELD_INVALID,
                    "Dòng xuất qua 242 thiếu hoặc sai lịch phân bổ, tài khoản chi phí hay đơn vị."));
        }
        for (Card card : planned) {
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
                                    card.deferredAccount(), BigDecimal.ZERO, BigDecimal.ONE, null, null, null, null)));
            if (problem.isPresent()) {
                return problem;
            }
            if (cards.existsByCodeIgnoreCase(card.code())) {
                return Optional.of(new BusinessException(
                        AccountingErrorCode.DEFERRED_EXPENSE_CODE_TAKEN,
                        "Đã có thẻ chi phí chờ phân bổ mã " + card.code() + "."));
            }
        }
        return Optional.empty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(PostingEnvelope envelope, JsonNode payload, UUID entryId) {
        for (Card card : cards(envelope, payload)) {
            locks.exclusiveRecord(DeferredExpenseRecognitionService.codeLock(card.code()));
            DeferredExpense saved = cards.saveAndFlush(new DeferredExpense(new DeferredExpense.Content(
                    card.code(),
                    card.name(),
                    card.orgUnitId(),
                    card.deferredAccount(),
                    card.expenseAccount(),
                    card.amount(),
                    BigDecimal.ZERO,
                    card.months(),
                    card.start(),
                    null,
                    new DeferredExpense.Source(envelope.documentType(), envelope.documentId()))));
            platform.notifyChange(DeferredExpenseService.TOPIC, saved.requireId());
        }
    }

    /** Các dòng qua 242 có giá trị; dòng giá trị 0 không có gì để phân bổ. */
    private static List<Card> cards(PostingEnvelope envelope, JsonNode payload) {
        List<Card> found = new ArrayList<>();
        for (JsonNode line : payload.path("lines").values()) {
            JsonNode months = line.path("allocationMonths");
            BigDecimal amount = new BigDecimal(line.path("amount").asString());
            if (months.isMissingNode() || months.isNull() || amount.signum() == 0) {
                continue;
            }
            String name = line.path("itemName").asString();
            found.add(new Card(
                    envelope.docNo() + "-" + line.path("lineNo").asInt(),
                    name.length() <= 200 ? name : name.substring(0, 200),
                    UUID.fromString(line.path("expenseOrgUnitId").asString()),
                    line.path("expenseAccountCode").asString(),
                    line.path("allocationExpenseAccountCode").asString(),
                    amount,
                    months.asInt(),
                    LocalDate.parse(line.path("allocationStart").asString())));
        }
        return found;
    }
}
