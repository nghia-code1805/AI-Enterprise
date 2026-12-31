package vn.mep.accounting.internal.allocation;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.ReversalProblems;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.openitem.OpenItemBook;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.ReversalRequest;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;

/**
 * Chứng từ ghi nhận chi phí chờ phân bổ (ADR 0039): lập, sửa, xóa nháp, trình ({@code accounting.expense-recognition:create}),
 * duyệt và trả về ({@code :approve}), xem ({@code :read}). Duyệt đủ cấp thì cùng transaction: tạo thẻ, ghi bút toán {@code MANUAL}
 * Nợ 242 (và thuế GTGT được khấu trừ) / Có 331 của nhà cung cấp, rồi {@code POSTED}; lỗi nào cũng hỏng cả lần duyệt. Ghi nhận
 * sai thì lập phiếu đảo (ADR 0070), duyệt đòi đăng nhập hai lớp: thẻ thành "đã hủy" và nhả mã.
 */
@Service
public class DeferredExpenseRecognitionService {

    static final String TOPIC = "acc.deferred_expense_recognition";

    private static final String READ = "accounting.expense-recognition:read";
    private static final String CREATE = "accounting.expense-recognition:create";
    private static final String APPROVE = "accounting.expense-recognition:approve";
    static final int MAX_PERIODS = 1200;

    /** Tài khoản phải trả người bán; số hiệu cấp 1, danh mục TT99 không có tài khoản con. */
    private static final String PAYABLE_ACCOUNT = "331";

    private final DeferredExpenseRecognitionRepository recognitions;
    private final DeferredExpenseRepository cards;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final OpenItemBook openItems;
    private final Clock clock;
    private final StepUp stepUp;
    private final DataScopes scopes;

    DeferredExpenseRecognitionService(
            DeferredExpenseRecognitionRepository recognitions,
            DeferredExpenseRepository cards,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            OpenItemBook openItems,
            Clock clock,
            StepUp stepUp,
            DataScopes scopes) {
        this.recognitions = recognitions;
        this.cards = cards;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
        this.openItems = openItems;
        this.clock = clock;
        this.stepUp = stepUp;
        this.scopes = scopes;
    }

    /** Điều kiện lọc danh sách; trường trống là không lọc. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID orgUnitId,
            @Nullable UUID supplierId) {}

    /**
     * Chứng từ có ngày trong {@code [from, to]}, ở phạm vi của người xem.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:read')")
    @Transactional(readOnly = true)
    public Page<DeferredExpenseRecognition> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<DeferredExpenseRecognition> inRange =
                (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        Page<DeferredExpenseRecognition> page = recognitions.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.of(filter.q()).in("docNo", "cardCode", "cardName", "invoiceNo", "description")),
                pageable);
        List<UUID> ids = page.map(DeferredExpenseRecognition::requireId).getContent();
        Map<UUID, UUID> reversed = new HashMap<>();
        recognitions
                .findByReversalOfIdIn(ids)
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(document -> document.showReversedBy(reversed.get(document.requireId())));
        return page;
    }

    @PreAuthorize("hasAuthority('accounting.expense-recognition:read')")
    @Transactional(readOnly = true)
    public DeferredExpenseRecognition get(UUID id) {
        return withReversal(readable(id));
    }

    /**
     * Lập chứng từ nháp; kiểm dạng và mã thẻ ngay (kiểm tài khoản, đối tượng và kỳ lúc trình).
     *
     * @throws BusinessException {@code DEFERRED_EXPENSE_INVALID}, {@code DEFERRED_EXPENSE_CODE_TAKEN}
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:create')")
    @Transactional
    public DeferredExpenseRecognition create(DeferredExpenseRecognition.Content content) {
        requireScope(CREATE, content.orgUnitId());
        DeferredExpenseRecognition.Content checked = checked(content);
        locks.exclusiveRecord(codeLock(checked.cardCode()));
        requireCodeFree(checked.cardCode(), new UUID(0, 0));
        DeferredExpenseRecognition saved = recognitions.saveAndFlush(new DeferredExpenseRecognition(checked));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Sửa chứng từ nháp (thay cả nội dung).
     *
     * @throws BusinessException {@code DEFERRED_EXPENSE_INVALID}, {@code DEFERRED_EXPENSE_CODE_TAKEN}, {@code CONFLICT},
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:create')")
    @Transactional
    public DeferredExpenseRecognition update(
            UUID id, long expectedVersion, DeferredExpenseRecognition.Content content) {
        DeferredExpenseRecognition recognition = writable(id, CREATE);
        ETags.requireVersion(recognition, expectedVersion);
        requireScope(CREATE, content.orgUnitId());
        requireNotReversal(recognition);
        requireDraft(recognition, "Chỉ sửa được chứng từ ghi nhận còn nháp.");
        DeferredExpenseRecognition.Content checked = checked(content);
        locks.exclusiveRecord(codeLock(checked.cardCode()));
        requireCodeFree(checked.cardCode(), id);
        recognition.change(checked);
        DeferredExpenseRecognition saved = recognitions.saveAndFlush(recognition);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        DeferredExpenseRecognition recognition = writable(id, CREATE);
        ETags.requireVersion(recognition, expectedVersion);
        requireDraft(recognition, "Chỉ xóa được chứng từ ghi nhận còn nháp.");
        recognitions.delete(recognition);
        recognitions.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm như lúc ghi sổ (tài khoản hạch toán được, nhà cung cấp dùng được, kỳ đang mở) rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException các lỗi của sổ cái, {@code DEFERRED_EXPENSE_CODE_TAKEN}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:create')")
    @Transactional
    public DeferredExpenseRecognition submit(UUID id, @Nullable String comment) {
        DeferredExpenseRecognition recognition = writable(id, CREATE);
        UUID originalId = recognition.getReversalOfId();
        if (originalId == null) {
            requireCodeFree(recognition.getCardCode(), id);
            ledger.check(recognition.getOrgUnitId(), recognition.getDocDate(), ledgerLines(recognition), false);
            requireAllocationPostable(recognition);
        } else {
            requireReversible(find(originalId), false);
            ledger.check(
                    recognition.getOrgUnitId(), recognition.getDocDate(), ledger.mirrorOf(entryOf(originalId)), true);
        }
        lifecycle.submit(recognition, comment);
        DeferredExpenseRecognition saved = recognitions.saveAndFlush(recognition);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì tạo thẻ, ghi bút toán và chuyển {@code POSTED} trong cùng transaction.
     *
     * @throws BusinessException {@code CONFLICT}, {@code DEFERRED_EXPENSE_CODE_TAKEN}, các lỗi của khung chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:approve')")
    @Transactional
    public DeferredExpenseRecognition approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        DeferredExpenseRecognition recognition = writable(id, APPROVE);
        ETags.requireVersion(recognition, expectedVersion);
        UUID originalId = recognition.getReversalOfId();
        if (originalId != null) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(recognition, comment, exceptionReason);
        DeferredExpenseRecognition saved = recognitions.saveAndFlush(recognition);
        if (originalId != null) {
            if (status == DocumentStatus.APPROVED) {
                cancel(saved, originalId);
                saved = recognitions.saveAndFlush(saved);
            } else {
                requireReversible(find(originalId), false);
            }
        } else if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa của AccountingLocks: cây tài khoản (chia sẻ) trước khóa bản ghi, rồi mới ghi sổ.
            locks.shared(AccountingLocks.ACCOUNT_TREE);
            requireAllocationPostable(saved);
            locks.exclusiveRecord(codeLock(saved.getCardCode()));
            if (cards.existsByCodeIgnoreCase(saved.getCardCode())) {
                throw codeTaken(saved.getCardCode());
            }
            DeferredExpense card = cards.saveAndFlush(new DeferredExpense(new DeferredExpense.Content(
                    saved.getCardCode(),
                    saved.getCardName(),
                    saved.getCardOrgUnitId(),
                    saved.getDeferredAccount(),
                    saved.getExpenseAccount(),
                    saved.getAmount(),
                    BigDecimal.ZERO,
                    saved.getPeriods(),
                    saved.getAllocationStart(),
                    saved.requireId(),
                    null)));
            ledger.post(posting(saved, ledgerLines(saved), null));
            lifecycle.markPosted(saved);
            saved = recognitions.saveAndFlush(saved);
            platform.notifyChange(DeferredExpenseService.TOPIC, card.requireId());
        }
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Trả chứng từ đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:approve')")
    @Transactional
    public DeferredExpenseRecognition returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        DeferredExpenseRecognition recognition = writable(id, APPROVE);
        ETags.requireVersion(recognition, expectedVersion);
        lifecycle.returnToDraft(recognition, comment);
        DeferredExpenseRecognition saved = recognitions.saveAndFlush(recognition);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Lập phiếu đảo nháp (ADR 0070). Ghi sổ phiếu đảo thì thẻ thành "đã hủy", công nợ 331 đóng lại và mã thẻ dùng lại được.
     *
     * @throws BusinessException {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.expense-recognition:create')")
    @Transactional
    public DeferredExpenseRecognition reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        DeferredExpenseRecognition original = recognitions.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        ReversalRequest request = ReversalRequest.of(original, docDate, reason, clock);
        recognitions.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        requireReversible(original, false);
        DeferredExpenseRecognition saved = recognitions.saveAndFlush(DeferredExpenseRecognition.reversalOf(
                original, request.docDate(), "Đảo chứng từ ghi nhận " + original.getDocNo() + ": " + request.reason()));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('accounting.expense-recognition:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Tài khoản chi phí được phân bổ vào: 627, 641 hoặc 642. */
    static boolean isExpenseAccount(String account) {
        return account.startsWith("627") || account.startsWith("641") || account.startsWith("642");
    }

    /** Ghi sổ phiếu đảo và hủy thẻ. Thứ tự khóa của {@link AccountingLocks}: cây tài khoản, kỳ, đối tượng công nợ, rồi thẻ. */
    private void cancel(DeferredExpenseRecognition reversal, UUID originalId) {
        locks.shared(AccountingLocks.ACCOUNT_TREE);
        UUID entryId = entryOf(originalId);
        List<LedgerLine> lines = ledger.mirrorOf(entryId);
        ledger.check(reversal.getOrgUnitId(), reversal.getDocDate(), lines, true);
        requireReversible(find(originalId), true);
        DeferredExpense card = cards.findByRecognitionId(originalId).orElseThrow();
        card.cancel(reversal.getDocDate(), reversal.requireId());
        cards.saveAndFlush(card);
        ledger.post(posting(reversal, lines, entryId));
        lifecycle.markPosted(reversal);
        platform.notifyChange(DeferredExpenseService.TOPIC, card.requireId());
    }

    /** Nêu mọi lý do một lần; {@code locked} thì khóa công nợ và thẻ trước khi đọc. */
    private void requireReversible(DeferredExpenseRecognition original, boolean locked) {
        List<String> problems = new ArrayList<>();
        if (original.getStatus() != DocumentStatus.POSTED) {
            problems.add("Chỉ đảo được chứng từ ghi nhận đã ghi sổ.");
        } else if (original.getReversalOfId() != null) {
            problems.add("Chứng từ " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        } else {
            UUID id = original.requireId();
            if (openItems.isSettled(entryOf(id), locked)) {
                problems.add("Công nợ của chứng từ đã được khớp hoặc bù trừ; hủy lần khớp hoặc đảo chứng từ bù trừ"
                        + " trước.");
            }
            DeferredExpense card = (locked ? cards.findByRecognitionForUpdate(id) : cards.findByRecognitionId(id))
                    .orElseThrow(() -> new IllegalStateException("Chứng từ " + original.getDocNo() + " không có thẻ."));
            if (card.getStatus() == DeferredExpenseStatus.ENDED) {
                problems.add("Thẻ " + card.getCode() + " đã ghi giảm; đảo chứng từ ghi giảm trước.");
            } else if (card.isAllocated()) {
                problems.add("Thẻ " + card.getCode() + " đã phân bổ; đảo chứng từ phân bổ trước.");
            }
        }
        ReversalProblems.requireNone(problems);
    }

    private UUID entryOf(UUID documentId) {
        return ledger.manualEntryOf(DeferredExpenseRecognition.DOCUMENT_TYPE, documentId)
                .orElseThrow(() -> new IllegalStateException(
                        "Chứng từ ghi nhận " + documentId + " đã ghi sổ mà không có bút toán."));
    }

    private static void requireNotReversal(DeferredExpenseRecognition document) {
        if (document.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
    }

    /** Kiểm dạng; trả nội dung đã chuẩn hóa. */
    private static DeferredExpenseRecognition.Content checked(DeferredExpenseRecognition.Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!isPositiveVnd(content.amount())) {
            violations.add(new FieldViolation("amount", "Số tiền là số VND nguyên dương."));
        }
        if (content.vatAmount().signum() < 0
                || content.vatAmount().stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation("vatAmount", "Thuế GTGT là số VND nguyên không âm."));
        }
        if (content.periods() < 1 || content.periods() > MAX_PERIODS) {
            violations.add(new FieldViolation("periods", "Số tháng phân bổ từ 1 đến " + MAX_PERIODS + "."));
        }
        if (YearMonth.from(content.allocationStart()).isBefore(YearMonth.from(content.docDate()))) {
            violations.add(new FieldViolation(
                    "allocationStart", "Tháng bắt đầu phân bổ không được trước tháng của ngày chứng từ."));
        }
        if (!content.deferredAccount().startsWith("242")) {
            violations.add(
                    new FieldViolation("deferredAccount", "Chi phí chờ phân bổ phải là tài khoản bắt đầu bằng 242."));
        }
        if (!isExpenseAccount(content.expenseAccount())) {
            violations.add(new FieldViolation(
                    "expenseAccount", "Chi phí phân bổ phải là tài khoản bắt đầu bằng 627, 641, 642."));
        }
        String vatAccount = content.vatAccount();
        if (content.vatAmount().signum() > 0 && vatAccount == null) {
            violations.add(
                    new FieldViolation("vatAccount", "Có thuế GTGT thì phải chọn tài khoản thuế được khấu trừ."));
        }
        if (vatAccount != null && !vatAccount.startsWith("133")) {
            violations.add(
                    new FieldViolation("vatAccount", "Thuế GTGT được khấu trừ phải là tài khoản bắt đầu bằng 133."));
        }
        if (content.invoiceDate() != null && content.invoiceDate().isAfter(content.docDate())) {
            violations.add(new FieldViolation("invoiceDate", "Ngày hóa đơn không được sau ngày chứng từ."));
        }
        if (content.invoiceDate() != null && content.invoiceNo() == null) {
            violations.add(new FieldViolation("invoiceNo", "Có ngày hóa đơn thì phải có số hóa đơn."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.DEFERRED_EXPENSE_INVALID,
                    "Chứng từ ghi nhận chi phí chờ phân bổ không hợp lệ.",
                    violations);
        }
        return content;
    }

    /**
     * Tài khoản chi phí của thẻ phải hạch toán được và bộ phận chịu chi phí phải dùng được: kiểm bằng một bút toán thử (Nợ chi phí,
     * Có 242). Không kiểm ở đây thì thẻ tạo ra không phân bổ được và tài khoản 242 của thẻ không có đường sửa, làm hỏng mọi chứng từ
     * phân bổ về sau của thẻ (ADR 0039).
     */
    private void requireAllocationPostable(DeferredExpenseRecognition recognition) {
        ledger.check(
                recognition.getOrgUnitId(),
                recognition.getDocDate(),
                List.of(
                        new LedgerLine(
                                recognition.getExpenseAccount(),
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                null,
                                null,
                                null,
                                recognition.getCardOrgUnitId()),
                        new LedgerLine(
                                recognition.getDeferredAccount(),
                                BigDecimal.ZERO,
                                BigDecimal.ONE,
                                null,
                                null,
                                null,
                                null)),
                false);
    }

    private static boolean isPositiveVnd(BigDecimal amount) {
        return amount.signum() > 0 && amount.stripTrailingZeros().scale() <= 0;
    }

    private void requireCodeFree(String code, UUID self) {
        if (cards.existsByCodeIgnoreCase(code)
                || recognitions.existsOtherUnpostedWithCode(code, self, DocumentStatus.POSTED)) {
            throw codeTaken(code);
        }
    }

    private static BusinessException codeTaken(String code) {
        return new BusinessException(
                AccountingErrorCode.DEFERRED_EXPENSE_CODE_TAKEN,
                "Mã thẻ " + code + " đã có hoặc đang được chứng từ ghi nhận khác giữ.",
                List.of(new FieldViolation("cardCode", "Mã thẻ đã được dùng.")));
    }

    static String codeLock(String code) {
        return "acc.deferred_expense.code:" + code.toLowerCase(Locale.ROOT);
    }

    private static void requireDraft(DeferredExpenseRecognition recognition, String message) {
        if (recognition.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    /** Nợ 242, Nợ thuế GTGT được khấu trừ (nếu có), Có 331 của nhà cung cấp theo tổng thanh toán. */
    private static List<LedgerLine> ledgerLines(DeferredExpenseRecognition recognition) {
        List<LedgerLine> lines = new ArrayList<>();
        String text = recognition.getDescription();
        lines.add(new LedgerLine(
                recognition.getDeferredAccount(), recognition.getAmount(), BigDecimal.ZERO, text, null, null, null));
        String vatAccount = recognition.getVatAccount();
        if (vatAccount != null && recognition.getVatAmount().signum() > 0) {
            lines.add(new LedgerLine(vatAccount, recognition.getVatAmount(), BigDecimal.ZERO, text, null, null, null));
        }
        lines.add(new LedgerLine(
                PAYABLE_ACCOUNT,
                BigDecimal.ZERO,
                recognition.payable(),
                text,
                PartnerType.SUPPLIER,
                recognition.getSupplierId(),
                null));
        return lines;
    }

    private static LedgerPosting posting(
            DeferredExpenseRecognition recognition, List<LedgerLine> lines, @Nullable UUID reversalOfEntryId) {
        return new LedgerPosting(
                recognition.getOrgUnitId(),
                recognition.getDocDate(),
                LedgerSource.MANUAL,
                DeferredExpenseRecognition.DOCUMENT_TYPE,
                recognition.requireId(),
                recognition.getDocNo(),
                null,
                reversalOfEntryId,
                recognition.getDescription(),
                lines);
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "chứng từ ghi nhận");
    }

    private DeferredExpenseRecognition readable(UUID id) {
        DeferredExpenseRecognition document = find(id);
        if (!scopes.of(READ).contains(document.getOrgUnitId())) {
            throw notFound(id);
        }
        return document;
    }

    private DeferredExpenseRecognition writable(UUID id, String permission) {
        DeferredExpenseRecognition document = find(id);
        requireScope(permission, document.getOrgUnitId());
        return document;
    }

    /** Điền phiếu đảo để màn hình biết còn đảo được không. */
    private DeferredExpenseRecognition withReversal(DeferredExpenseRecognition document) {
        document.showReversedBy(recognitions
                .findByReversalOfId(document.requireId())
                .map(DeferredExpenseRecognition::requireId)
                .orElse(null));
        return document;
    }

    private DeferredExpenseRecognition find(UUID id) {
        return recognitions.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(
                CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ ghi nhận chi phí chờ phân bổ " + id);
    }
}
