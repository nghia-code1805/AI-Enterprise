package vn.mep.accounting.internal.disposal;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
import vn.mep.platform.kernel.ReversalRequest;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.StockDateGuard;

/**
 * Chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ (ADR 0070): lập, sửa, tính lại, xóa nháp, trình, đảo
 * ({@code accounting.asset-disposal:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}). Người lập chọn thẻ, hệ thống tính số; lúc
 * trình và mỗi lần duyệt số tính lại phải trùng. Duyệt phiếu đảo đòi đăng nhập hai lớp.
 */
@Service
public class AssetDisposalService {

    static final String TOPIC = "acc.asset_disposal";

    private final AssetDisposalRepository disposals;
    private final DisposalCards cards;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final StockDateGuard costingDates;
    private final PlatformApi platform;
    private final Clock clock;
    private final StepUp stepUp;

    AssetDisposalService(
            AssetDisposalRepository disposals,
            DisposalCards cards,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            StockDateGuard costingDates,
            PlatformApi platform,
            Clock clock,
            StepUp stepUp) {
        this.disposals = disposals;
        this.cards = cards;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.costingDates = costingDates;
        this.platform = platform;
        this.clock = clock;
        this.stepUp = stepUp;
    }

    /** @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:read')")
    @Transactional(readOnly = true)
    public Page<AssetDisposal> page(
            LocalDate from,
            LocalDate to,
            @Nullable DocumentStatus status,
            @Nullable AssetDisposalKind kind,
            Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return disposals.page(from, to, status, kind, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.asset-disposal:read')")
    @Transactional(readOnly = true)
    public AssetDisposal get(UUID id) {
        return loaded(find(id));
    }

    /** @throws BusinessException {@code ASSET_DISPOSAL_INVALID} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposal create(AssetDisposal.Header header, List<DisposalCards.Selection> selections) {
        requireValid(header);
        return saved(new AssetDisposal(header, cards.compute(header.kind(), header.docDate(), selections, false)));
    }

    /**
     * Thay cả nội dung của chứng từ nháp.
     *
     * @throws BusinessException {@code CONFLICT}, {@code ASSET_DISPOSAL_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposal update(
            UUID id, long expectedVersion, AssetDisposal.Header header, List<DisposalCards.Selection> selections) {
        AssetDisposal disposal = editable(id, expectedVersion, "Chỉ sửa được chứng từ ghi giảm còn nháp.");
        requireValid(header);
        disposal.change(header, cards.compute(header.kind(), header.docDate(), selections, false));
        return saved(disposal);
    }

    /**
     * Tính lại dòng của chứng từ nháp theo thẻ hiện tại.
     *
     * @throws BusinessException {@code CONFLICT}, {@code ASSET_DISPOSAL_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposal recalculate(UUID id, long expectedVersion) {
        AssetDisposal disposal = editable(id, expectedVersion, "Chỉ tính lại được chứng từ ghi giảm còn nháp.");
        disposal.replaceLines(recomputed(disposal, false));
        return saved(disposal);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        AssetDisposal disposal = find(id);
        ETags.requireVersion(disposal, expectedVersion);
        requireDraft(disposal, "Chỉ xóa được chứng từ ghi giảm còn nháp.");
        disposals.delete(disposal);
        disposals.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm lại thẻ và số, kiểm như lúc ghi sổ.
     *
     * @throws BusinessException {@code ASSET_DISPOSAL_INVALID}, {@code ASSET_DISPOSAL_STALE}, {@code NOT_REVERSIBLE}, {@code COSTING_CLOSED},
     *     các lỗi của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposal submit(UUID id, @Nullable String comment) {
        AssetDisposal disposal = loaded(find(id));
        List<LedgerLine> lines = DisposalEntry.of(disposal);
        requireCostingOpen(disposal, lines);
        requireCurrent(disposal, false);
        ledger.check(disposal.getOrgUnitId(), disposal.getDocDate(), lines, disposal.getReversalOfId() != null);
        lifecycle.submit(disposal, comment);
        return saved(disposal);
    }

    /**
     * Duyệt một cấp; mỗi cấp đều kiểm lại số. Duyệt đủ cấp thì khóa thẻ, đóng (phiếu đảo: mở lại) thẻ, ghi sổ và chuyển {@code POSTED} trong cùng
     * transaction.
     *
     * @throws BusinessException như {@link #submit}, thêm {@code CONFLICT} và các lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:approve')")
    @Transactional
    public AssetDisposal approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        AssetDisposal disposal = loaded(find(id));
        ETags.requireVersion(disposal, expectedVersion);
        UUID originalId = disposal.getReversalOfId();
        if (originalId != null) {
            stepUp.require();
        }
        requireCostingOpen(disposal, DisposalEntry.of(disposal));
        DocumentStatus status = lifecycle.approve(disposal, comment, exceptionReason);
        AssetDisposal saved = disposals.saveAndFlush(disposal);
        if (status != DocumentStatus.APPROVED) {
            requireCurrent(saved, false);
        } else {
            // Thứ tự khóa của AccountingLocks: cây tài khoản trước thẻ. Phiếu đảo khóa độc quyền để không có bảng khấu
            // hao, phân bổ nào ghi sổ
            // chen giữa lúc kiểm và lúc thẻ dùng lại (bảng đó không có thẻ này nên không gặp nhau ở khóa thẻ).
            if (originalId == null) {
                locks.shared(AccountingLocks.ACCOUNT_TREE);
            } else {
                locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            }
            requireCurrent(saved, true);
            if (originalId == null) {
                cards.close(saved);
            } else {
                cards.reopen(find(originalId));
            }
            ledger.post(posting(saved));
            lifecycle.markPosted(saved);
        }
        return saved(saved);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:approve')")
    @Transactional
    public AssetDisposal returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        AssetDisposal disposal = find(id);
        ETags.requireVersion(disposal, expectedVersion);
        lifecycle.returnToDraft(disposal, comment);
        return saved(disposal);
    }

    /**
     * Lập phiếu đảo nháp. Ghi sổ phiếu đảo thì thẻ dùng lại với đúng số trước khi ghi giảm.
     *
     * @throws BusinessException {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposal reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        AssetDisposal original = disposals.findForUpdate(id).orElseThrow(() -> notFound(id));
        ReversalRequest request = ReversalRequest.of(original, docDate, reason, clock);
        disposals.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        requireReversible(original, false);
        return saved(AssetDisposal.reversalOf(
                original, request.docDate(), "Đảo chứng từ ghi giảm " + original.getDocNo() + ": " + request.reason()));
    }

    @PreAuthorize("hasAuthority('accounting.asset-disposal:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Thẻ và số lúc này phải đúng như trên chứng từ; {@code locked} thì khóa thẻ trước khi đọc. */
    private void requireCurrent(AssetDisposal disposal, boolean locked) {
        UUID originalId = disposal.getReversalOfId();
        if (originalId != null) {
            requireReversible(find(originalId), locked);
            return;
        }
        List<AssetDisposalLine.Content> onDocument =
                disposal.sortedLines().stream().map(AssetDisposalLine::content).toList();
        List<AssetDisposalLine.Content> now = recomputed(disposal, locked);
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < onDocument.size(); i++) {
            if (!onDocument.get(i).equals(now.get(i))) {
                violations.add(new FieldViolation(
                        "lines[" + i + "]", "Số liệu hoặc tài khoản của thẻ đã đổi so với lúc tính."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.ASSET_DISPOSAL_STALE,
                    "Thẻ đã đổi so với lúc tính chứng từ ghi giảm; tính lại rồi trình duyệt lại.",
                    violations);
        }
    }

    private List<AssetDisposalLine.Content> recomputed(AssetDisposal disposal, boolean locked) {
        return cards.compute(disposal.getKind(), disposal.getDocDate(), DisposalCards.selectionsOf(disposal), locked);
    }

    private void requireReversible(AssetDisposal original, boolean locked) {
        List<String> problems = new ArrayList<>();
        if (original.getStatus() != DocumentStatus.POSTED) {
            problems.add("Chỉ đảo được chứng từ ghi giảm đã ghi sổ.");
        } else if (original.getReversalOfId() != null) {
            problems.add("Chứng từ " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        } else {
            problems.addAll(cards.reversalProblems(original, locked));
        }
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    String.join(" ", problems),
                    problems.stream()
                            .map(problem -> new FieldViolation("reversal", problem))
                            .toList());
        }
    }

    private void requireCostingOpen(AssetDisposal disposal, List<LedgerLine> lines) {
        if (DisposalEntry.touchesProductionOverhead(lines)) {
            costingDates.requireOpen(disposal.getDocDate());
        }
    }

    private static void requireValid(AssetDisposal.Header header) {
        if (header.minutesDate().isAfter(header.docDate())) {
            throw new BusinessException(
                    AccountingErrorCode.ASSET_DISPOSAL_INVALID,
                    "Chứng từ ghi giảm không hợp lệ.",
                    List.of(new FieldViolation("minutesDate", "Ngày biên bản không được sau ngày ghi giảm.")));
        }
    }

    private LedgerPosting posting(AssetDisposal disposal) {
        UUID original = disposal.getReversalOfId();
        UUID reversalOfEntry = original == null
                ? null
                : ledger.manualEntryOf(AssetDisposal.DOCUMENT_TYPE, original)
                        .orElseThrow(() -> new IllegalStateException(
                                "Chứng từ ghi giảm gốc " + original + " đã ghi sổ mà không có bút toán."));
        return new LedgerPosting(
                disposal.getOrgUnitId(),
                disposal.getDocDate(),
                LedgerSource.MANUAL,
                AssetDisposal.DOCUMENT_TYPE,
                disposal.requireId(),
                disposal.getDocNo(),
                null,
                reversalOfEntry,
                disposal.getReason(),
                DisposalEntry.of(disposal));
    }

    /** Nạp để sửa dòng; khóa này đã tăng {@code version} một lần nên so với số người gọi gửi cộng một. */
    private AssetDisposal editable(UUID id, long expectedVersion, String message) {
        AssetDisposal disposal = disposals.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(disposal, expectedVersion + 1);
        requireDraft(disposal, message);
        if (disposal.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        return disposal;
    }

    private static void requireDraft(AssetDisposal disposal, String message) {
        if (disposal.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private AssetDisposal saved(AssetDisposal disposal) {
        AssetDisposal saved = disposals.saveAndFlush(disposal);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private AssetDisposal find(UUID id) {
        return disposals.findById(id).orElseThrow(() -> notFound(id));
    }

    private static AssetDisposal loaded(AssetDisposal disposal) {
        disposal.sortedLines();
        return disposal;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ ghi giảm " + id);
    }
}
