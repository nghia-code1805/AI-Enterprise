package vn.mep.accounting.internal.allocation;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StepUp;

/**
 * Chứng từ chạy phân bổ ACC-ALLOC (ADR 0039): lập cho một tháng (hệ thống tính dòng từ thẻ, người dùng không nhập số), tính lại,
 * xóa nháp, trình và đảo ({@code accounting.allocation:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Mỗi tháng một chứng từ còn hiệu lực; muốn tính lại tháng đã ghi sổ thì đảo chứng từ cũ.</li>
 *   <li>Mỗi dòng nhớ số đã phân bổ của thẻ lúc tính; lúc trình và duyệt thẻ phải còn đúng số đó, nếu không là
 *       {@code ALLOCATION_STALE} (có chứng từ phân bổ khác ghi sổ trước, hoặc đảo khi tháng sau đã ghi sổ). Vì vậy chạy trùng
 *       hay sai thứ tự không thể cộng số đã phân bổ hai lần.</li>
 *   <li>Duyệt đủ cấp thì cùng transaction: khóa thẻ {@code FOR UPDATE}, cộng số đã phân bổ, ghi bút toán {@code MANUAL} (Nợ chi phí
 *       phân bổ theo tài khoản và bộ phận, Có 242 theo tài khoản chi phí chờ phân bổ) rồi {@code POSTED}. Duyệt <b>phiếu đảo</b> đòi đăng nhập
 *       hai lớp như phiếu kế toán (ADR 0023).</li>
 * </ul>
 */
@Service
public class AllocationRunService {

    static final String TOPIC = "acc.allocation_run";

    /** Khóa advisory theo tenant: các lần lập xếp hàng để không có hai chứng từ cho một tháng. */
    private static final String RUN_LOCK = "acc.allocation_run";

    private final AllocationRunRepository runs;
    private final DeferredExpenseRepository cards;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;
    private final StepUp stepUp;

    AllocationRunService(
            AllocationRunRepository runs,
            DeferredExpenseRepository cards,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            Clock clock,
            StepUp stepUp) {
        this.runs = runs;
        this.cards = cards;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
        this.stepUp = stepUp;
    }

    /**
     * Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.allocation:read')")
    @Transactional(readOnly = true)
    public Page<AllocationRun> page(LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return status == null
                ? runs.findByDocDateBetween(from, to, pageable)
                : runs.findByDocDateBetweenAndStatus(from, to, status, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.allocation:read')")
    @Transactional(readOnly = true)
    public AllocationRun get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Lập chứng từ nháp cho tháng {@code year}/{@code month}: tính phân bổ của mọi thẻ đến hạn.
     *
     * @throws BusinessException {@code VALIDATION}, {@code ALLOCATION_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.allocation:create')")
    @Transactional
    public AllocationRun create(UUID orgUnitId, int year, int month, @Nullable String description) {
        YearMonth period = period(year, month);
        locks.exclusive(RUN_LOCK);
        if (runs.countEffective(year, month, DocumentStatus.POSTED) > 0) {
            throw new BusinessException(
                    AccountingErrorCode.ALLOCATION_INVALID,
                    "Tháng " + month + "/" + year
                            + " đã có chứng từ phân bổ còn hiệu lực; đảo chứng từ cũ nếu cần tính lại.");
        }
        String text = description == null || description.isBlank()
                ? "Phân bổ chi phí chờ phân bổ tháng " + month + "/" + year
                : description.strip();
        AllocationRun saved = runs.saveAndFlush(new AllocationRun(orgUnitId, period, text, compute(period)));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Tính lại dòng của chứng từ nháp theo thẻ hiện tại (sau khi thẻ đổi hoặc chứng từ bị báo {@code ALLOCATION_STALE}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code ALLOCATION_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.allocation:create')")
    @Transactional
    public AllocationRun recalculate(UUID id, long expectedVersion) {
        AllocationRun run = runs.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(run, expectedVersion + 1);
        if (run.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireDraft(run, "Chỉ tính lại được chứng từ phân bổ còn nháp.");
        run.replaceLines(compute(run.period()));
        AllocationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.allocation:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        AllocationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        requireDraft(run, "Chỉ xóa được chứng từ phân bổ còn nháp.");
        runs.delete(run);
        runs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm thẻ còn đúng số đã phân bổ lúc tính, kiểm như lúc ghi sổ (tài khoản, bộ phận, kỳ đang mở) rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code ALLOCATION_STALE}, các lỗi của sổ cái, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.allocation:create')")
    @Transactional
    public AllocationRun submit(UUID id, @Nullable String comment) {
        AllocationRun run = loaded(find(id));
        requireFresh(run, cardsById(run));
        ledger.check(run.getOrgUnitId(), run.getDocDate(), ledgerLines(run), run.getReversalOfId() != null);
        lifecycle.submit(run, comment);
        AllocationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì khóa thẻ, cộng (phiếu đảo: trừ) số đã phân bổ, ghi bút toán và chuyển {@code POSTED} trong
     * cùng transaction. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp (ADR 0023).
     *
     * @throws BusinessException {@code CONFLICT}, {@code ALLOCATION_STALE}, các lỗi của khung chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.allocation:approve')")
    @Transactional
    public AllocationRun approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        AllocationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        boolean reversal = run.getReversalOfId() != null;
        if (reversal) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(run, comment, exceptionReason);
        AllocationRun saved = runs.saveAndFlush(run);
        if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa của AccountingLocks: cây tài khoản (chia sẻ) trước khi khóa các thẻ, rồi mới ghi sổ.
            locks.shared(AccountingLocks.ACCOUNT_TREE);
            loaded(saved);
            Map<UUID, DeferredExpense> locked = lockedCards(saved);
            requireFresh(saved, locked);
            for (AllocationRunLine line : saved.sortedLines()) {
                DeferredExpense card = Objects.requireNonNull(locked.get(line.getDeferredExpenseId()), "card");
                if (reversal) {
                    card.removeAllocation(line.getAmount());
                } else {
                    card.addAllocation(line.getAmount());
                }
            }
            cards.flush();
            ledger.post(posting(saved));
            lifecycle.markPosted(saved);
            saved = runs.saveAndFlush(saved);
            for (UUID cardId : locked.keySet()) {
                platform.notifyChange(DeferredExpenseService.TOPIC, cardId);
            }
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Trả chứng từ đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.allocation:approve')")
    @Transactional
    public AllocationRun returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        AllocationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        lifecycle.returnToDraft(run, comment);
        AllocationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ: cùng dòng, ngày {@code docDate} (mặc định hôm nay). Ghi sổ phiếu đảo thì bút toán
     * đổi bên và số đã phân bổ của các thẻ trở về như trước lần chạy.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.allocation:create')")
    @Transactional
    public AllocationRun reverse(UUID id, @Nullable LocalDate docDate, @Nullable String description) {
        AllocationRun original = runs.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ phân bổ đã ghi sổ.");
        }
        if (original.getReversalOfId() != null) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    "Chứng từ " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        }
        runs.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ phân bổ " + original.getDocNo()
                : description.strip();
        AllocationRun saved = runs.saveAndFlush(
                AllocationRun.reversalOf(original, docDate == null ? LocalDate.now(clock) : docDate, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('accounting.allocation:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Phân bổ của mọi thẻ đến hạn trong tháng, theo mã thẻ; rỗng thì báo lỗi. */
    private List<AllocationRunLine.Content> compute(YearMonth period) {
        List<AllocationRunLine.Content> lines = new ArrayList<>();
        for (DeferredExpense card : cards.findActiveOrderByCode()) {
            BigDecimal amount = card.allocationFor(period);
            if (amount.signum() > 0) {
                lines.add(new AllocationRunLine.Content(
                        card.requireId(),
                        amount,
                        card.getAllocatedAmount(),
                        card.getExpenseAccount(),
                        card.getDeferredAccount(),
                        card.getOrgUnitId()));
            }
        }
        if (lines.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.ALLOCATION_INVALID,
                    "Không có thẻ chi phí chờ phân bổ nào đến hạn phân bổ trong tháng " + period.getMonthValue() + "/"
                            + period.getYear() + ".");
        }
        return lines;
    }

    private Map<UUID, DeferredExpense> cardsById(AllocationRun run) {
        Set<UUID> ids = run.sortedLines().stream()
                .map(AllocationRunLine::getDeferredExpenseId)
                .collect(Collectors.toSet());
        Map<UUID, DeferredExpense> byId = new HashMap<>();
        cards.findAllById(ids).forEach(card -> byId.put(card.requireId(), card));
        return byId;
    }

    /** Khóa {@code FOR UPDATE} các thẻ của chứng từ (theo id) rồi trả theo id. */
    private Map<UUID, DeferredExpense> lockedCards(AllocationRun run) {
        Set<UUID> ids = run.sortedLines().stream()
                .map(AllocationRunLine::getDeferredExpenseId)
                .collect(Collectors.toSet());
        Map<UUID, DeferredExpense> byId = new TreeMap<>();
        for (DeferredExpense card : cards.findAllForUpdate(ids)) {
            byId.put(card.requireId(), card);
        }
        return byId;
    }

    /** Thẻ của mọi dòng phải còn đúng số đã phân bổ lúc tính. */
    private static void requireFresh(AllocationRun run, Map<UUID, DeferredExpense> byId) {
        List<FieldViolation> violations = new ArrayList<>();
        for (AllocationRunLine line : run.sortedLines()) {
            DeferredExpense card = byId.get(line.getDeferredExpenseId());
            if (card == null) {
                violations.add(new FieldViolation(
                        "lines[" + (line.getLineNo() - 1) + "]", "Không còn thẻ chi phí chờ phân bổ."));
            } else if (card.getStatus() == DeferredExpenseStatus.CANCELLED) {
                violations.add(new FieldViolation(
                        "lines[" + (line.getLineNo() - 1) + "]",
                        "Thẻ " + card.getCode() + " đã hủy vì chứng từ ghi nhận bị đảo."));
            } else if (card.getStatus() == DeferredExpenseStatus.ENDED) {
                violations.add(new FieldViolation(
                        "lines[" + (line.getLineNo() - 1) + "]",
                        "Thẻ " + card.getCode() + " đã kết thúc sớm ngày " + card.getEndedOn()
                                + "; muốn đảo phân bổ thì đảo chứng từ ghi giảm trước."));
            } else if (card.getAllocatedAmount().compareTo(line.getAllocatedBefore()) != 0) {
                violations.add(new FieldViolation(
                        "lines[" + (line.getLineNo() - 1) + "]",
                        "Số đã phân bổ của thẻ " + card.getCode() + " là "
                                + card.getAllocatedAmount().toPlainString() + ", khác "
                                + line.getAllocatedBefore().toPlainString() + " lúc tính."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.ALLOCATION_STALE,
                    "Số đã phân bổ của thẻ đã đổi so với lúc tính chứng từ phân bổ; tính lại rồi trình duyệt lại.",
                    violations);
        }
    }

    /**
     * Dòng bút toán theo thứ tự cố định: Nợ chi phí gộp theo (tài khoản, bộ phận), rồi Có 242 gộp theo tài khoản; phiếu đảo
     * đổi bên. Thứ tự và cách gộp giống nhau ở chứng từ gốc và phiếu đảo nên bút toán đảo là ảnh đổi bên đúng của bút toán gốc.
     */
    private static List<LedgerLine> ledgerLines(AllocationRun run) {
        Map<String, BigDecimal> expense = new TreeMap<>();
        Map<String, UUID> expenseUnit = new HashMap<>();
        Map<String, BigDecimal> deferred = new TreeMap<>();
        for (AllocationRunLine line : run.sortedLines()) {
            String key = line.getExpenseAccount() + "|" + line.getOrgUnitId();
            expense.merge(key, line.getAmount(), BigDecimal::add);
            expenseUnit.put(key, line.getOrgUnitId());
            deferred.merge(line.getDeferredAccount(), line.getAmount(), BigDecimal::add);
        }
        boolean reversal = run.getReversalOfId() != null;
        String text = run.getDescription();
        List<LedgerLine> lines = new ArrayList<>();
        expense.forEach((key, amount) -> lines.add(new LedgerLine(
                key.substring(0, key.indexOf('|')), amount, BigDecimal.ZERO, text, null, null, expenseUnit.get(key))));
        deferred.forEach((account, amount) ->
                lines.add(new LedgerLine(account, BigDecimal.ZERO, amount, text, null, null, null)));
        return reversal ? lines.stream().map(LedgerLine::reversed).toList() : lines;
    }

    private LedgerPosting posting(AllocationRun run) {
        UUID reversalOfEntry = null;
        UUID original = run.getReversalOfId();
        if (original != null) {
            reversalOfEntry = ledger.manualEntryOf(AllocationRun.DOCUMENT_TYPE, original)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ phân bổ gốc " + original + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                run.getOrgUnitId(),
                run.getDocDate(),
                LedgerSource.MANUAL,
                AllocationRun.DOCUMENT_TYPE,
                run.requireId(),
                run.getDocNo(),
                null,
                reversalOfEntry,
                run.getDescription(),
                ledgerLines(run));
    }

    private static YearMonth period(int year, int month) {
        if (year < 2000 || year > 2999 || month < 1 || month > 12) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Tháng phân bổ không hợp lệ.",
                    List.of(new FieldViolation("month", "Tháng từ 1 đến 12, năm từ 2000 đến 2999.")));
        }
        return YearMonth.of(year, month);
    }

    private static void requireDraft(AllocationRun run, String message) {
        if (run.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private AllocationRun find(UUID id) {
        return runs.findById(id).orElseThrow(() -> notFound(id));
    }

    private static AllocationRun loaded(AllocationRun run) {
        run.sortedLines();
        return run;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ phân bổ " + id);
    }
}
