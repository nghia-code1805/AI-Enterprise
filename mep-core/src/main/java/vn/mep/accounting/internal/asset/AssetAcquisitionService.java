package vn.mep.accounting.internal.asset;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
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
 * Chứng từ ghi tăng TSCĐ FA-ACQ (ADR 0038): lập, sửa, xóa nháp, trình ({@code accounting.asset-acquisition:create}), duyệt và trả
 * về ({@code :approve}), xem ({@code :read}). Duyệt đủ cấp thì cùng transaction: tạo thẻ TSCĐ, ghi bút toán {@code MANUAL} Nợ
 * nguyên giá (và thuế GTGT được khấu trừ) / Có 331 của nhà cung cấp, rồi {@code POSTED}; lỗi nào cũng hỏng cả lần duyệt.
 * Ghi tăng sai thì lập phiếu đảo (ADR 0070), duyệt đòi đăng nhập hai lớp: thẻ thành "đã hủy" và nhả mã.
 */
@Service
public class AssetAcquisitionService {

    static final String TOPIC = "acc.asset_acquisition";

    private static final String READ = "accounting.asset-acquisition:read";
    private static final String CREATE = "accounting.asset-acquisition:create";
    private static final String APPROVE = "accounting.asset-acquisition:approve";
    static final int MAX_LIFE_MONTHS = 1200;

    /** Tài khoản phải trả người bán; số hiệu cấp 1, danh mục TT99 không có tài khoản con. */
    private static final String PAYABLE_ACCOUNT = "331";

    private final AssetAcquisitionRepository acquisitions;
    private final FixedAssetRepository assets;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final OpenItemBook openItems;
    private final Clock clock;
    private final StepUp stepUp;
    private final DataScopes scopes;

    AssetAcquisitionService(
            AssetAcquisitionRepository acquisitions,
            FixedAssetRepository assets,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            OpenItemBook openItems,
            Clock clock,
            StepUp stepUp,
            DataScopes scopes) {
        this.acquisitions = acquisitions;
        this.assets = assets;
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
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:read')")
    @Transactional(readOnly = true)
    public Page<AssetAcquisition> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<AssetAcquisition> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        Page<AssetAcquisition> page = acquisitions.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.of(filter.q())
                                .in("docNo", "assetCode", "assetName", "invoiceNo", "description")),
                pageable);
        List<UUID> ids = page.map(AssetAcquisition::requireId).getContent();
        Map<UUID, UUID> reversed = new HashMap<>();
        acquisitions
                .findByReversalOfIdIn(ids)
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(document -> document.showReversedBy(reversed.get(document.requireId())));
        return page;
    }

    @PreAuthorize("hasAuthority('accounting.asset-acquisition:read')")
    @Transactional(readOnly = true)
    public AssetAcquisition get(UUID id) {
        return withReversal(readable(id));
    }

    /**
     * Lập chứng từ nháp; kiểm dạng và mã thẻ ngay (kiểm tài khoản, đối tượng và kỳ lúc trình).
     *
     * @throws BusinessException {@code VALIDATION}, {@code ASSET_INVALID}, {@code ASSET_CODE_TAKEN}
     */
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:create')")
    @Transactional
    public AssetAcquisition create(AssetAcquisition.Content content) {
        requireScope(CREATE, content.orgUnitId());
        AssetAcquisition.Content checked = checked(content);
        locks.exclusiveRecord(codeLock(checked.assetCode()));
        requireCodeFree(checked.assetCode(), new UUID(0, 0));
        AssetAcquisition saved = acquisitions.saveAndFlush(new AssetAcquisition(checked));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Sửa chứng từ nháp (thay cả nội dung).
     *
     * @throws BusinessException {@code VALIDATION}, {@code ASSET_INVALID}, {@code ASSET_CODE_TAKEN}, {@code CONFLICT},
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:create')")
    @Transactional
    public AssetAcquisition update(UUID id, long expectedVersion, AssetAcquisition.Content content) {
        AssetAcquisition acquisition = writable(id, CREATE);
        ETags.requireVersion(acquisition, expectedVersion);
        requireScope(CREATE, content.orgUnitId());
        requireNotReversal(acquisition);
        requireDraft(acquisition, "Chỉ sửa được chứng từ ghi tăng còn nháp.");
        AssetAcquisition.Content checked = checked(content);
        locks.exclusiveRecord(codeLock(checked.assetCode()));
        requireCodeFree(checked.assetCode(), id);
        acquisition.change(checked);
        AssetAcquisition saved = acquisitions.saveAndFlush(acquisition);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        AssetAcquisition acquisition = writable(id, CREATE);
        ETags.requireVersion(acquisition, expectedVersion);
        requireDraft(acquisition, "Chỉ xóa được chứng từ ghi tăng còn nháp.");
        acquisitions.delete(acquisition);
        acquisitions.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm như lúc ghi sổ (tài khoản hạch toán được, nhà cung cấp dùng được, kỳ đang mở) rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException các lỗi của sổ cái, {@code ASSET_CODE_TAKEN}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:create')")
    @Transactional
    public AssetAcquisition submit(UUID id, @Nullable String comment) {
        AssetAcquisition acquisition = writable(id, CREATE);
        UUID originalId = acquisition.getReversalOfId();
        if (originalId == null) {
            requireCodeFree(acquisition.getAssetCode(), id);
            ledger.check(acquisition.getOrgUnitId(), acquisition.getDocDate(), ledgerLines(acquisition), false);
            requireDepreciationPostable(acquisition);
        } else {
            requireReversible(find(originalId), false);
            ledger.check(
                    acquisition.getOrgUnitId(), acquisition.getDocDate(), ledger.mirrorOf(entryOf(originalId)), true);
        }
        lifecycle.submit(acquisition, comment);
        AssetAcquisition saved = acquisitions.saveAndFlush(acquisition);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì tạo thẻ TSCĐ, ghi bút toán và chuyển {@code POSTED} trong cùng transaction.
     *
     * @throws BusinessException {@code CONFLICT}, {@code ASSET_CODE_TAKEN}, các lỗi của khung chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:approve')")
    @Transactional
    public AssetAcquisition approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        AssetAcquisition acquisition = writable(id, APPROVE);
        ETags.requireVersion(acquisition, expectedVersion);
        UUID originalId = acquisition.getReversalOfId();
        if (originalId != null) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(acquisition, comment, exceptionReason);
        AssetAcquisition saved = acquisitions.saveAndFlush(acquisition);
        if (originalId != null) {
            if (status == DocumentStatus.APPROVED) {
                cancel(saved, originalId);
                saved = acquisitions.saveAndFlush(saved);
            } else {
                requireReversible(find(originalId), false);
            }
        } else if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa của AccountingLocks: cây tài khoản (chia sẻ) trước khóa bản ghi, rồi mới ghi sổ.
            locks.shared(AccountingLocks.ACCOUNT_TREE);
            requireDepreciationPostable(saved);
            locks.exclusiveRecord(codeLock(saved.getAssetCode()));
            if (assets.existsByCodeIgnoreCase(saved.getAssetCode())) {
                throw codeTaken(saved.getAssetCode());
            }
            FixedAsset card = assets.saveAndFlush(new FixedAsset(new FixedAsset.Content(
                    saved.getAssetCode(),
                    saved.getAssetName(),
                    saved.getAssetOrgUnitId(),
                    saved.getAssetAccount(),
                    saved.getAccumulatedAccount(),
                    saved.getExpenseAccount(),
                    saved.getCost(),
                    BigDecimal.ZERO,
                    saved.getUsefulLifeMonths(),
                    saved.getInServiceDate(),
                    saved.requireId(),
                    null)));
            ledger.post(posting(saved, ledgerLines(saved), null));
            lifecycle.markPosted(saved);
            saved = acquisitions.saveAndFlush(saved);
            platform.notifyChange(FixedAssetService.TOPIC, card.requireId());
        }
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Trả chứng từ đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:approve')")
    @Transactional
    public AssetAcquisition returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        AssetAcquisition acquisition = writable(id, APPROVE);
        ETags.requireVersion(acquisition, expectedVersion);
        lifecycle.returnToDraft(acquisition, comment);
        AssetAcquisition saved = acquisitions.saveAndFlush(acquisition);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Lập phiếu đảo nháp (ADR 0070). Ghi sổ phiếu đảo thì thẻ thành "đã hủy", công nợ 331 đóng lại và mã thẻ dùng lại được.
     *
     * @throws BusinessException {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.asset-acquisition:create')")
    @Transactional
    public AssetAcquisition reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        AssetAcquisition original = acquisitions.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        ReversalRequest request = ReversalRequest.of(original, docDate, reason, clock);
        acquisitions.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        requireReversible(original, false);
        AssetAcquisition saved = acquisitions.saveAndFlush(AssetAcquisition.reversalOf(
                original, request.docDate(), "Đảo chứng từ ghi tăng " + original.getDocNo() + ": " + request.reason()));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('accounting.asset-acquisition:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Ghi sổ phiếu đảo và hủy thẻ. Thứ tự khóa của {@link AccountingLocks}: cây tài khoản, kỳ, đối tượng công nợ, rồi thẻ. */
    private void cancel(AssetAcquisition reversal, UUID originalId) {
        locks.shared(AccountingLocks.ACCOUNT_TREE);
        UUID entryId = entryOf(originalId);
        List<LedgerLine> lines = ledger.mirrorOf(entryId);
        ledger.check(reversal.getOrgUnitId(), reversal.getDocDate(), lines, true);
        requireReversible(find(originalId), true);
        FixedAsset card = assets.findByAcquisitionId(originalId).orElseThrow();
        card.cancel(reversal.getDocDate(), reversal.requireId());
        assets.saveAndFlush(card);
        ledger.post(posting(reversal, lines, entryId));
        lifecycle.markPosted(reversal);
        platform.notifyChange(FixedAssetService.TOPIC, card.requireId());
    }

    /** Nêu mọi lý do một lần; {@code locked} thì khóa công nợ và thẻ trước khi đọc. */
    private void requireReversible(AssetAcquisition original, boolean locked) {
        List<String> problems = new ArrayList<>();
        if (original.getStatus() != DocumentStatus.POSTED) {
            problems.add("Chỉ đảo được chứng từ ghi tăng đã ghi sổ.");
        } else if (original.getReversalOfId() != null) {
            problems.add("Chứng từ " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        } else {
            UUID id = original.requireId();
            if (openItems.isSettled(entryOf(id), locked)) {
                problems.add("Công nợ của chứng từ đã được khớp hoặc bù trừ; hủy lần khớp hoặc đảo chứng từ bù trừ"
                        + " trước.");
            }
            FixedAsset card = (locked ? assets.findByAcquisitionForUpdate(id) : assets.findByAcquisitionId(id))
                    .orElseThrow(() -> new IllegalStateException("Chứng từ " + original.getDocNo() + " không có thẻ."));
            if (card.getStatus() == FixedAssetStatus.DISPOSED) {
                problems.add("Thẻ " + card.getCode() + " đã ghi giảm; đảo chứng từ ghi giảm trước.");
            } else if (card.isDepreciated()) {
                problems.add("Thẻ " + card.getCode() + " đã khấu hao; đảo chứng từ khấu hao trước.");
            }
        }
        ReversalProblems.requireNone(problems);
    }

    private UUID entryOf(UUID documentId) {
        return ledger.manualEntryOf(AssetAcquisition.DOCUMENT_TYPE, documentId)
                .orElseThrow(() -> new IllegalStateException(
                        "Chứng từ ghi tăng " + documentId + " đã ghi sổ mà không có bút toán."));
    }

    private static void requireNotReversal(AssetAcquisition document) {
        if (document.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
    }

    /** Kiểm dạng; trả nội dung đã chuẩn hóa (cắt khoảng trắng, số hiệu tài khoản và mã thẻ giữ nguyên chữ). */
    private static AssetAcquisition.Content checked(AssetAcquisition.Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!isPositiveVnd(content.cost())) {
            violations.add(new FieldViolation("cost", "Nguyên giá là số VND nguyên dương."));
        }
        if (content.vatAmount().signum() < 0
                || content.vatAmount().stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation("vatAmount", "Thuế GTGT là số VND nguyên không âm."));
        }
        if (content.usefulLifeMonths() < 1 || content.usefulLifeMonths() > MAX_LIFE_MONTHS) {
            violations.add(
                    new FieldViolation("usefulLifeMonths", "Số tháng sử dụng từ 1 đến " + MAX_LIFE_MONTHS + "."));
        }
        requireAccount(violations, "assetAccount", content.assetAccount(), "Nguyên giá", "211", "213");
        requireAccount(violations, "accumulatedAccount", content.accumulatedAccount(), "Hao mòn", "214");
        requireAccount(violations, "expenseAccount", content.expenseAccount(), "Chi phí khấu hao", "627", "641", "642");
        String vatAccount = content.vatAccount();
        if (content.vatAmount().signum() > 0 && vatAccount == null) {
            violations.add(
                    new FieldViolation("vatAccount", "Có thuế GTGT thì phải chọn tài khoản thuế được khấu trừ."));
        }
        if (vatAccount != null) {
            requireAccount(violations, "vatAccount", vatAccount, "Thuế GTGT được khấu trừ", "133");
        }
        if (content.invoiceDate() != null && content.invoiceDate().isAfter(content.docDate())) {
            violations.add(new FieldViolation("invoiceDate", "Ngày hóa đơn không được sau ngày chứng từ."));
        }
        if (content.invoiceDate() != null && content.invoiceNo() == null) {
            violations.add(new FieldViolation("invoiceNo", "Có ngày hóa đơn thì phải có số hóa đơn."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.ASSET_INVALID, "Chứng từ ghi tăng tài sản cố định không hợp lệ.", violations);
        }
        return content;
    }

    /**
     * Tài khoản hao mòn và chi phí khấu hao của thẻ phải hạch toán được và bộ phận sử dụng phải dùng được: kiểm bằng một bút toán thử
     * (Nợ chi phí, Có hao mòn). Không kiểm ở đây thì thẻ tạo ra không khấu hao được và không có đường sửa tài khoản hao mòn, làm
     * hỏng mọi chứng từ khấu hao về sau của tenant (ADR 0038).
     */
    private void requireDepreciationPostable(AssetAcquisition acquisition) {
        ledger.check(
                acquisition.getOrgUnitId(),
                acquisition.getDocDate(),
                List.of(
                        new LedgerLine(
                                acquisition.getExpenseAccount(),
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                null,
                                null,
                                null,
                                acquisition.getAssetOrgUnitId()),
                        new LedgerLine(
                                acquisition.getAccumulatedAccount(),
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

    private static void requireAccount(
            List<FieldViolation> violations, String field, String account, String label, String... prefixes) {
        for (String prefix : prefixes) {
            if (account.startsWith(prefix)) {
                return;
            }
        }
        violations.add(new FieldViolation(
                field, label + " phải là tài khoản bắt đầu bằng " + String.join(", ", prefixes) + "."));
    }

    private void requireCodeFree(String code, UUID self) {
        if (assets.existsByCodeIgnoreCase(code)
                || acquisitions.existsOtherUnpostedWithCode(code, self, DocumentStatus.POSTED)) {
            throw codeTaken(code);
        }
    }

    private static BusinessException codeTaken(String code) {
        return new BusinessException(
                AccountingErrorCode.ASSET_CODE_TAKEN,
                "Mã thẻ " + code + " đã có hoặc đang được chứng từ ghi tăng khác giữ.",
                List.of(new FieldViolation("assetCode", "Mã thẻ đã được dùng.")));
    }

    /** Khóa advisory theo mã thẻ: chứng từ ghi tăng và hóa đơn mua tài sản cùng xếp hàng ở đây. */
    static String codeLock(String code) {
        return "acc.fixed_asset.code:" + code.toLowerCase(Locale.ROOT);
    }

    private static void requireDraft(AssetAcquisition acquisition, String message) {
        if (acquisition.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    /** Nợ nguyên giá, Nợ thuế GTGT được khấu trừ (nếu có), Có 331 của nhà cung cấp theo tổng thanh toán. */
    private static List<LedgerLine> ledgerLines(AssetAcquisition acquisition) {
        List<LedgerLine> lines = new ArrayList<>();
        String text = acquisition.getDescription();
        lines.add(new LedgerLine(
                acquisition.getAssetAccount(), acquisition.getCost(), BigDecimal.ZERO, text, null, null, null));
        String vatAccount = acquisition.getVatAccount();
        if (vatAccount != null && acquisition.getVatAmount().signum() > 0) {
            lines.add(new LedgerLine(vatAccount, acquisition.getVatAmount(), BigDecimal.ZERO, text, null, null, null));
        }
        lines.add(new LedgerLine(
                PAYABLE_ACCOUNT,
                BigDecimal.ZERO,
                acquisition.payable(),
                text,
                PartnerType.SUPPLIER,
                acquisition.getSupplierId(),
                null));
        return lines;
    }

    private static LedgerPosting posting(
            AssetAcquisition acquisition, List<LedgerLine> lines, @Nullable UUID reversalOfEntryId) {
        return new LedgerPosting(
                acquisition.getOrgUnitId(),
                acquisition.getDocDate(),
                LedgerSource.MANUAL,
                AssetAcquisition.DOCUMENT_TYPE,
                acquisition.requireId(),
                acquisition.getDocNo(),
                null,
                reversalOfEntryId,
                acquisition.getDescription(),
                lines);
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "chứng từ ghi tăng");
    }

    private AssetAcquisition readable(UUID id) {
        AssetAcquisition document = find(id);
        if (!scopes.of(READ).contains(document.getOrgUnitId())) {
            throw notFound(id);
        }
        return document;
    }

    private AssetAcquisition writable(UUID id, String permission) {
        AssetAcquisition document = find(id);
        requireScope(permission, document.getOrgUnitId());
        return document;
    }

    /** Điền phiếu đảo để màn hình biết còn đảo được không. */
    private AssetAcquisition withReversal(AssetAcquisition document) {
        document.showReversedBy(acquisitions
                .findByReversalOfId(document.requireId())
                .map(AssetAcquisition::requireId)
                .orElse(null));
        return document;
    }

    private AssetAcquisition find(UUID id) {
        return acquisitions.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(
                CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ ghi tăng tài sản cố định " + id);
    }
}
