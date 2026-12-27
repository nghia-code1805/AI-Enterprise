package vn.mep.accounting.internal.profit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.closing.ClosingBalanceReader;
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
 * Chuyển lợi nhuận đầu năm (ADR 0071): lập cho một năm, tính lại, xóa nháp, trình và đảo ({@code accounting.profit-transfer:create}), duyệt và trả về
 * ({@code :approve}), xem ({@code :read}). Hệ thống tính số còn phải chuyển của từng tài khoản 4212 từ sổ cái; năm trước phải kết chuyển xong. Số tính
 * lại lúc trình và mỗi lần duyệt phải trùng. Duyệt đủ cấp thì ghi sổ cùng transaction.
 */
@Service
public class ProfitTransferService {

    static final String TOPIC = "acc.profit_transfer";

    static final String DEFAULT_TARGET = "4211";

    /** Khóa advisory theo tenant: lập, đảo và ghi sổ chứng từ chuyển lợi nhuận xếp hàng. */
    private static final String TRANSFER_LOCK = "acc.profit_transfer";

    private final ProfitTransferRepository transfers;
    private final RetainedProfitReader profits;
    private final ClosingBalanceReader closingBalances;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final StepUp stepUp;

    ProfitTransferService(
            ProfitTransferRepository transfers,
            RetainedProfitReader profits,
            ClosingBalanceReader closingBalances,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            StepUp stepUp) {
        this.transfers = transfers;
        this.profits = profits;
        this.closingBalances = closingBalances;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.platform = platform;
        this.stepUp = stepUp;
    }

    /** Chứng từ của một năm, lọc theo trạng thái nếu có. */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:read')")
    @Transactional(readOnly = true)
    public Page<ProfitTransfer> page(int year, @Nullable DocumentStatus status, Pageable pageable) {
        return status == null
                ? transfers.findByFiscalYear(year, pageable)
                : transfers.findByFiscalYearAndStatus(year, status, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.profit-transfer:read')")
    @Transactional(readOnly = true)
    public ProfitTransfer get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Lập chứng từ nháp ngày 01/01 của {@code year}. {@code targetAccount} trống là 4211.
     *
     * @throws BusinessException {@code VALIDATION}, {@code PROFIT_TRANSFER_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:create')")
    @Transactional
    public ProfitTransfer create(
            UUID orgUnitId, int year, @Nullable String targetAccount, @Nullable String description) {
        String target = target(targetAccount);
        locks.exclusive(TRANSFER_LOCK);
        requireNoUnposted(year);
        String text = description == null || description.isBlank()
                ? "Chuyển lợi nhuận chưa phân phối tới hết năm " + (year - 1)
                : description.strip();
        ProfitTransfer saved = transfers.saveAndFlush(new ProfitTransfer(orgUnitId, year, target, text, compute(year)));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code PROFIT_TRANSFER_INVALID}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:create')")
    @Transactional
    public ProfitTransfer recalculate(UUID id, long expectedVersion) {
        ProfitTransfer transfer = transfers.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần.
        ETags.requireVersion(transfer, expectedVersion + 1);
        if (transfer.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireDraft(transfer, "Chỉ tính lại được chứng từ còn nháp.");
        transfer.replaceLines(compute(transfer.getFiscalYear()));
        ProfitTransfer saved = transfers.saveAndFlush(transfer);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        ProfitTransfer transfer = find(id);
        ETags.requireVersion(transfer, expectedVersion);
        requireDraft(transfer, "Chỉ xóa được chứng từ còn nháp.");
        transfers.delete(transfer);
        transfers.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code PROFIT_TRANSFER_STALE}, {@code PROFIT_TRANSFER_INVALID}, các lỗi của sổ cái */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:create')")
    @Transactional
    public ProfitTransfer submit(UUID id, @Nullable String comment) {
        ProfitTransfer transfer = loaded(find(id));
        requireFresh(transfer);
        ledger.check(
                transfer.getOrgUnitId(),
                transfer.getDocDate(),
                ledgerLines(transfer),
                transfer.getReversalOfId() != null);
        lifecycle.submit(transfer, comment);
        ProfitTransfer saved = transfers.saveAndFlush(transfer);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp; đủ cấp thì ghi sổ cùng transaction. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp.
     *
     * @throws BusinessException {@code CONFLICT}, {@code PROFIT_TRANSFER_STALE}, {@code PROFIT_TRANSFER_INVALID}, các lỗi của khung chứng từ và
     *     của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:approve')")
    @Transactional
    public ProfitTransfer approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        ProfitTransfer transfer = find(id);
        ETags.requireVersion(transfer, expectedVersion);
        if (transfer.getReversalOfId() != null) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(transfer, comment, exceptionReason);
        ProfitTransfer saved = transfers.saveAndFlush(transfer);
        boolean last = status == DocumentStatus.APPROVED;
        if (last) {
            // Độc quyền: không bút toán nào ghi xen giữa lúc so lại số và lúc commit (như ADR 0042).
            locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            locks.exclusive(TRANSFER_LOCK);
        }
        requireFresh(loaded(saved));
        if (last) {
            ledger.post(posting(saved));
            lifecycle.markPosted(saved);
            saved = transfers.saveAndFlush(saved);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:approve')")
    @Transactional
    public ProfitTransfer returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        ProfitTransfer transfer = find(id);
        ETags.requireVersion(transfer, expectedVersion);
        lifecycle.returnToDraft(transfer, comment);
        ProfitTransfer saved = transfers.saveAndFlush(transfer);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp cùng ngày 01/01; tháng 1 phải còn mở khi duyệt.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}, {@code PROFIT_TRANSFER_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.profit-transfer:create')")
    @Transactional
    public ProfitTransfer reverse(UUID id, @Nullable String description) {
        ProfitTransfer original = transfers.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ đã ghi sổ.");
        }
        if (original.getReversalOfId() != null) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    "Chứng từ " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        }
        transfers.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        locks.exclusive(TRANSFER_LOCK);
        requireNoUnposted(original.getFiscalYear());
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ chuyển lợi nhuận " + original.getDocNo()
                : description.strip();
        ProfitTransfer saved = transfers.saveAndFlush(ProfitTransfer.reversalOf(original, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('accounting.profit-transfer:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    private List<ProfitTransferLine.Content> compute(int year) {
        requirePreviousYearClosedOut(year);
        List<ProfitTransferLine.Content> lines = profits.outstanding(year);
        if (lines.isEmpty()) {
            throw invalid("Năm " + year + " không còn lợi nhuận nào phải chuyển từ 4212 sang 4211.");
        }
        return lines;
    }

    /** Phiếu đảo chỉ cần sổ cái nhận được; chứng từ thường phải còn đúng số của sổ cái. */
    private void requireFresh(ProfitTransfer transfer) {
        if (transfer.getReversalOfId() != null) {
            return;
        }
        requirePreviousYearClosedOut(transfer.getFiscalYear());
        List<ProfitTransferLine.Content> now = profits.outstanding(transfer.getFiscalYear());
        List<ProfitTransferLine.Content> recorded =
                transfer.sortedLines().stream().map(ProfitTransferLine::content).toList();
        boolean same = now.size() == recorded.size();
        for (int i = 0; same && i < now.size(); i++) {
            same = now.get(i).sameAs(recorded.get(i));
        }
        if (!same) {
            throw new BusinessException(
                    AccountingErrorCode.PROFIT_TRANSFER_STALE,
                    "Số lợi nhuận còn phải chuyển đã đổi so với lúc tính chứng từ; tính lại rồi trình duyệt lại.",
                    List.of(new FieldViolation(
                            "lines",
                            "Sổ cái hiện còn phải chuyển (lãi dương, lỗ âm) "
                                    + total(now).toPlainString() + ", chứng từ ghi "
                                    + total(recorded).toPlainString() + ".")));
        }
    }

    private static BigDecimal total(List<ProfitTransferLine.Content> lines) {
        return lines.stream()
                .map(ProfitTransferLine.Content::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .negate();
    }

    private void requirePreviousYearClosedOut(int year) {
        var open = closingBalances.balances(LocalDate.of(year - 1, 12, 31));
        if (!open.isEmpty()) {
            throw invalid("Cuối năm " + (year - 1) + " còn số dư chưa kết chuyển ở tài khoản "
                    + String.join(", ", open.keySet()) + "; kết chuyển năm đó trước.");
        }
    }

    /** Mỗi năm chỉ một chứng từ chưa ghi sổ (kể cả phiếu đảo), để hai chứng từ không cùng chuyển một số dư. */
    private void requireNoUnposted(int year) {
        if (transfers.countByFiscalYearAndStatusNot(year, DocumentStatus.POSTED) > 0) {
            throw invalid("Năm " + year
                    + " đang có chứng từ chuyển lợi nhuận chưa ghi sổ; duyệt hoặc xóa chứng từ đó trước.");
        }
    }

    /** Lãi: Nợ 4212 / Có 4211. Lỗ: Nợ 4211 / Có 4212. Phiếu đảo đổi bên từng dòng. */
    private static List<LedgerLine> ledgerLines(ProfitTransfer transfer) {
        String text = transfer.getDescription();
        String target = transfer.getTargetAccount();
        List<LedgerLine> lines = new ArrayList<>();
        for (ProfitTransferLine line : transfer.sortedLines()) {
            boolean profit = line.getAmount().signum() < 0;
            BigDecimal amount = line.getAmount().abs();
            String debit = profit ? line.getAccountCode() : target;
            String credit = profit ? target : line.getAccountCode();
            lines.add(new LedgerLine(debit, amount, BigDecimal.ZERO, text, null, null, null));
            lines.add(new LedgerLine(credit, BigDecimal.ZERO, amount, text, null, null, null));
        }
        return transfer.getReversalOfId() != null
                ? lines.stream().map(LedgerLine::reversed).toList()
                : lines;
    }

    private LedgerPosting posting(ProfitTransfer transfer) {
        UUID reversalOfEntry = null;
        UUID original = transfer.getReversalOfId();
        if (original != null) {
            reversalOfEntry = ledger.entryOf(LedgerSource.MANUAL, ProfitTransfer.DOCUMENT_TYPE, original)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ chuyển lợi nhuận gốc " + original + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                transfer.getOrgUnitId(),
                transfer.getDocDate(),
                LedgerSource.MANUAL,
                ProfitTransfer.DOCUMENT_TYPE,
                transfer.requireId(),
                transfer.getDocNo(),
                null,
                reversalOfEntry,
                transfer.getDescription(),
                ledgerLines(transfer));
    }

    private static String target(@Nullable String account) {
        if (account == null || account.isBlank()) {
            return DEFAULT_TARGET;
        }
        String code = account.strip().toUpperCase(Locale.ROOT);
        if (!code.startsWith(DEFAULT_TARGET) || code.length() > 20) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Tài khoản nhận không hợp lệ.",
                    List.of(new FieldViolation(
                            "targetAccount", "Số hiệu phải bắt đầu bằng " + DEFAULT_TARGET + ", tối đa 20 ký tự.")));
        }
        return code;
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(AccountingErrorCode.PROFIT_TRANSFER_INVALID, detail);
    }

    private static void requireDraft(ProfitTransfer transfer, String message) {
        if (transfer.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private ProfitTransfer find(UUID id) {
        return transfers.findById(id).orElseThrow(() -> notFound(id));
    }

    private static ProfitTransfer loaded(ProfitTransfer transfer) {
        transfer.sortedLines();
        return transfer;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ chuyển lợi nhuận " + id);
    }
}
