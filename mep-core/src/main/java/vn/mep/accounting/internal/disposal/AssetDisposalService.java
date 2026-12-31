package vn.mep.accounting.internal.disposal;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
import vn.mep.platform.kernel.StockDateGuard;
import vn.mep.platform.kernel.TextSearch;

/**
 * Chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ (ADR 0070): lập, sửa, tính lại, xóa nháp, trình, đảo
 * ({@code accounting.asset-disposal:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}). Người lập chọn thẻ, hệ thống tính số; lúc
 * trình và mỗi lần duyệt số tính lại phải trùng. Duyệt phiếu đảo đòi đăng nhập hai lớp.
 */
@Service
public class AssetDisposalService {

    static final String TOPIC = "acc.asset_disposal";

    private static final String READ = "accounting.asset-disposal:read";
    private static final String CREATE = "accounting.asset-disposal:create";
    private static final String APPROVE = "accounting.asset-disposal:approve";

    private final AssetDisposalRepository disposals;
    private final DisposalCards cards;
    private final DisposalInvoices invoices;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final StockDateGuard costingDates;
    private final PlatformApi platform;
    private final Clock clock;
    private final StepUp stepUp;
    private final DataScopes scopes;

    AssetDisposalService(
            AssetDisposalRepository disposals,
            DisposalCards cards,
            DisposalInvoices invoices,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            StockDateGuard costingDates,
            PlatformApi platform,
            Clock clock,
            StepUp stepUp,
            DataScopes scopes) {
        this.disposals = disposals;
        this.cards = cards;
        this.invoices = invoices;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.costingDates = costingDates;
        this.platform = platform;
        this.clock = clock;
        this.stepUp = stepUp;
        this.scopes = scopes;
    }

    /** Điều kiện lọc danh sách; trường trống là không lọc. {@code missingInvoice} chỉ lấy lần nhượng bán đang có hiệu lực mà chưa gắn hóa đơn bán. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID orgUnitId,
            @Nullable AssetDisposalKind kind,
            boolean missingInvoice) {}

    /**
     * Chứng từ có ngày trong {@code [from, to]}, ở phạm vi của người xem.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:read')")
    @Transactional(readOnly = true)
    public Page<AssetDisposal> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<AssetDisposal> missing = Specification.unrestricted();
        if (filter.missingInvoice()) {
            List<UUID> ids = disposals.findSalesWithoutInvoice(from, to);
            missing = (root, query, cb) ->
                    ids.isEmpty() ? cb.disjunction() : root.get("id").in(ids);
        }
        Specification<AssetDisposal> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        Page<AssetDisposal> page = disposals.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("kind", filter.kind()))
                        .and(missing)
                        .and(TextSearch.of(filter.q()).in("docNo", "minutesNo", "reason")),
                pageable);
        List<UUID> ids = page.map(AssetDisposal::requireId).getContent();
        Map<UUID, UUID> reversed = new HashMap<>();
        disposals
                .findByReversalOfIdIn(ids)
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(document -> document.showReversedBy(reversed.get(document.requireId())));
        return page;
    }

    @PreAuthorize("hasAuthority('accounting.asset-disposal:read')")
    @Transactional(readOnly = true)
    public AssetDisposalDetail get(UUID id) {
        return invoices.detail(loaded(withReversal(readable(id))));
    }

    /** @throws BusinessException {@code ASSET_DISPOSAL_INVALID} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposalDetail create(AssetDisposal.Header header, List<DisposalCards.Selection> selections) {
        requireScope(CREATE, header.orgUnitId());
        requireValid(header);
        return changed(new AssetDisposal(header, computed(header, selections)));
    }

    /**
     * Thay cả nội dung của chứng từ nháp.
     *
     * @throws BusinessException {@code CONFLICT}, {@code ASSET_DISPOSAL_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposalDetail update(
            UUID id, long expectedVersion, AssetDisposal.Header header, List<DisposalCards.Selection> selections) {
        AssetDisposal disposal = editable(id, expectedVersion, "Chỉ sửa được chứng từ ghi giảm còn nháp.");
        requireScope(CREATE, header.orgUnitId());
        requireValid(header);
        disposal.change(header, computed(header, selections));
        return changed(disposal);
    }

    /**
     * Tính lại dòng của chứng từ nháp theo thẻ hiện tại.
     *
     * @throws BusinessException {@code CONFLICT}, {@code ASSET_DISPOSAL_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposalDetail recalculate(UUID id, long expectedVersion) {
        AssetDisposal disposal = editable(id, expectedVersion, "Chỉ tính lại được chứng từ ghi giảm còn nháp.");
        disposal.replaceLines(recomputed(disposal, false));
        return changed(disposal);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        AssetDisposal disposal = writable(id, CREATE);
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
    public AssetDisposalDetail submit(UUID id, @Nullable String comment) {
        AssetDisposal disposal = loaded(writable(id, CREATE));
        List<LedgerLine> lines = DisposalEntry.of(disposal);
        requireCostingOpen(disposal, lines);
        requireCurrent(disposal, false);
        ledger.check(disposal.getOrgUnitId(), disposal.getDocDate(), lines, disposal.getReversalOfId() != null);
        lifecycle.submit(disposal, comment);
        return changed(disposal);
    }

    /**
     * Duyệt một cấp; mỗi cấp đều kiểm lại số. Duyệt đủ cấp thì khóa thẻ, đóng (phiếu đảo: mở lại) thẻ, ghi sổ và chuyển {@code POSTED} trong cùng
     * transaction.
     *
     * @throws BusinessException như {@link #submit}, thêm {@code CONFLICT} và các lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:approve')")
    @Transactional
    public AssetDisposalDetail approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        AssetDisposal disposal = loaded(writable(id, APPROVE));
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
        return changed(saved);
    }

    /** @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:approve')")
    @Transactional
    public AssetDisposalDetail returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        AssetDisposal disposal = writable(id, APPROVE);
        ETags.requireVersion(disposal, expectedVersion);
        lifecycle.returnToDraft(disposal, comment);
        return changed(disposal);
    }

    /**
     * Lập phiếu đảo nháp. Ghi sổ phiếu đảo thì thẻ dùng lại với đúng số trước khi ghi giảm.
     *
     * @throws BusinessException {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposalDetail reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        AssetDisposal original = disposals.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        ReversalRequest request = ReversalRequest.of(original, docDate, reason, clock);
        disposals.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        requireReversible(original, false);
        return changed(AssetDisposal.reversalOf(
                original, request.docDate(), "Đảo chứng từ ghi giảm " + original.getDocNo() + ": " + request.reason()));
    }

    /**
     * Gắn hóa đơn bán hoặc hóa đơn chi phí thanh lý đã ghi sổ (ADR 0070). Chứng từ không đổi, chỉ cách trình bày báo cáo đổi.
     *
     * @throws BusinessException {@code DISPOSAL_INVOICE_INVALID}, {@code PERIOD_NOT_OPEN}
     */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposalDetail attachInvoice(UUID id, DisposalInvoiceType type, String docNo) {
        AssetDisposal disposal = disposals.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, disposal.getOrgUnitId());
        boolean reversed = disposals
                .findByReversalOfId(id)
                .filter(reversal -> reversal.getStatus() == DocumentStatus.POSTED)
                .isPresent();
        if (disposal.getStatus() != DocumentStatus.POSTED || disposal.getReversalOfId() != null || reversed) {
            throw new BusinessException(
                    AccountingErrorCode.DISPOSAL_INVOICE_INVALID,
                    "Chỉ gắn hóa đơn vào chứng từ ghi giảm đã ghi sổ và chưa bị đảo.");
        }
        invoices.attach(disposal, type, docNo);
        platform.notifyChange(TOPIC, id);
        return invoices.detail(loaded(disposal));
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code DISPOSAL_INVOICE_INVALID}, {@code PERIOD_NOT_OPEN} */
    @PreAuthorize("hasAuthority('accounting.asset-disposal:create')")
    @Transactional
    public AssetDisposalDetail removeInvoice(UUID id, UUID linkId, String reason) {
        AssetDisposal disposal = disposals.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, disposal.getOrgUnitId());
        invoices.remove(disposal, linkId, reason);
        platform.notifyChange(TOPIC, id);
        return invoices.detail(loaded(disposal));
    }

    @PreAuthorize("hasAuthority('accounting.asset-disposal:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Dòng của các thẻ người lập chọn; thẻ ở đơn vị ngoài phạm vi của người đó thì không ghi giảm được. */
    private List<AssetDisposalLine.Content> computed(
            AssetDisposal.Header header, List<DisposalCards.Selection> selections) {
        List<AssetDisposalLine.Content> lines = cards.compute(header.kind(), header.docDate(), selections, false);
        for (int i = 0; i < lines.size(); i++) {
            scopes.requireWriteScope(CREATE, lines.get(i).orgUnitId(), "thẻ ở dòng " + (i + 1));
        }
        return lines;
    }

    /** Thẻ và số lúc này phải đúng như trên chứng từ; {@code locked} thì khóa thẻ trước khi đọc. */
    private void requireCurrent(AssetDisposal disposal, boolean locked) {
        UUID originalId = disposal.getReversalOfId();
        if (originalId != null) {
            // Khóa chứng từ gốc: không ai gắn thêm hóa đơn cho tới hết transaction.
            AssetDisposal original = locked
                    ? disposals.findForUpdate(originalId).orElseThrow(() -> notFound(originalId))
                    : find(originalId);
            requireReversible(original, locked);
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
            List<String> attached = invoices.effective(original.requireId());
            if (!attached.isEmpty()) {
                problems.add("Còn hóa đơn đang gắn (" + String.join(", ", attached) + "); gỡ trước.");
            }
        }
        ReversalProblems.requireNone(problems);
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
        requireScope(CREATE, disposal.getOrgUnitId());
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

    private AssetDisposalDetail changed(AssetDisposal disposal) {
        AssetDisposal saved = disposals.saveAndFlush(disposal);
        platform.notifyChange(TOPIC, saved.requireId());
        return invoices.detail(loaded(saved));
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "chứng từ ghi giảm");
    }

    private AssetDisposal readable(UUID id) {
        AssetDisposal document = find(id);
        if (!scopes.of(READ).contains(document.getOrgUnitId())) {
            throw notFound(id);
        }
        return document;
    }

    private AssetDisposal writable(UUID id, String permission) {
        AssetDisposal document = find(id);
        requireScope(permission, document.getOrgUnitId());
        return document;
    }

    /** Điền phiếu đảo để màn hình biết còn đảo được không. */
    private AssetDisposal withReversal(AssetDisposal document) {
        document.showReversedBy(disposals
                .findByReversalOfId(document.requireId())
                .map(AssetDisposal::requireId)
                .orElse(null));
        return document;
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
