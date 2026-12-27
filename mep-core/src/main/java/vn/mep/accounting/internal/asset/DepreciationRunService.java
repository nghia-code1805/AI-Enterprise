package vn.mep.accounting.internal.asset;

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
 * Chứng từ chạy khấu hao ACC-DEP (ADR 0038): lập cho một tháng (hệ thống tính dòng từ thẻ, người dùng không nhập số), tính lại,
 * xóa nháp, trình và đảo ({@code accounting.depreciation:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Mỗi tháng một chứng từ còn hiệu lực; muốn tính lại tháng đã ghi sổ thì đảo chứng từ cũ.</li>
 *   <li>Mỗi dòng nhớ hao mòn lũy kế của thẻ lúc tính; lúc trình và duyệt thẻ phải còn đúng số đó, nếu không là
 *       {@code DEPRECIATION_STALE} (có chứng từ khấu hao khác ghi sổ trước, hoặc đảo khi tháng sau đã ghi sổ). Vì vậy chạy trùng
 *       hay sai thứ tự không thể cộng hao mòn hai lần.</li>
 *   <li>Duyệt đủ cấp thì cùng transaction: khóa thẻ {@code FOR UPDATE}, cộng hao mòn, ghi bút toán {@code MANUAL} (Nợ chi phí
 *       khấu hao theo tài khoản và bộ phận, Có 214 theo tài khoản hao mòn) rồi {@code POSTED}. Duyệt <b>phiếu đảo</b> đòi đăng nhập
 *       hai lớp như phiếu kế toán (ADR 0023).</li>
 * </ul>
 */
@Service
public class DepreciationRunService {

    static final String TOPIC = "acc.depreciation_run";

    /** Khóa advisory theo tenant: các lần lập xếp hàng để không có hai chứng từ cho một tháng. */
    private static final String RUN_LOCK = "acc.depreciation_run";

    private final DepreciationRunRepository runs;
    private final FixedAssetRepository assets;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;
    private final StepUp stepUp;

    DepreciationRunService(
            DepreciationRunRepository runs,
            FixedAssetRepository assets,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            PlatformApi platform,
            Clock clock,
            StepUp stepUp) {
        this.runs = runs;
        this.assets = assets;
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
    @PreAuthorize("hasAuthority('accounting.depreciation:read')")
    @Transactional(readOnly = true)
    public Page<DepreciationRun> page(
            LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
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

    @PreAuthorize("hasAuthority('accounting.depreciation:read')")
    @Transactional(readOnly = true)
    public DepreciationRun get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Lập chứng từ nháp cho tháng {@code year}/{@code month}: tính khấu hao của mọi thẻ đến hạn.
     *
     * @throws BusinessException {@code VALIDATION}, {@code DEPRECIATION_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.depreciation:create')")
    @Transactional
    public DepreciationRun create(UUID orgUnitId, int year, int month, @Nullable String description) {
        YearMonth period = period(year, month);
        locks.exclusive(RUN_LOCK);
        if (runs.countEffective(year, month, DocumentStatus.POSTED) > 0) {
            throw new BusinessException(
                    AccountingErrorCode.DEPRECIATION_INVALID,
                    "Tháng " + month + "/" + year
                            + " đã có chứng từ khấu hao còn hiệu lực; đảo chứng từ cũ nếu cần tính lại.");
        }
        String text = description == null || description.isBlank()
                ? "Khấu hao tài sản cố định tháng " + month + "/" + year
                : description.strip();
        DepreciationRun saved = runs.saveAndFlush(new DepreciationRun(orgUnitId, period, text, compute(period)));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Tính lại dòng của chứng từ nháp theo thẻ hiện tại (sau khi thẻ đổi hoặc chứng từ bị báo {@code DEPRECIATION_STALE}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DEPRECIATION_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.depreciation:create')")
    @Transactional
    public DepreciationRun recalculate(UUID id, long expectedVersion) {
        DepreciationRun run = runs.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(run, expectedVersion + 1);
        if (run.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        requireDraft(run, "Chỉ tính lại được chứng từ khấu hao còn nháp.");
        run.replaceLines(compute(run.period()));
        DepreciationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.depreciation:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        DepreciationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        requireDraft(run, "Chỉ xóa được chứng từ khấu hao còn nháp.");
        runs.delete(run);
        runs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm thẻ còn đúng hao mòn lúc tính, kiểm như lúc ghi sổ (tài khoản, bộ phận, kỳ đang mở) rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code DEPRECIATION_STALE}, các lỗi của sổ cái, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.depreciation:create')")
    @Transactional
    public DepreciationRun submit(UUID id, @Nullable String comment) {
        DepreciationRun run = loaded(find(id));
        requireFresh(run, assetsById(run));
        ledger.check(run.getOrgUnitId(), run.getDocDate(), ledgerLines(run), run.getReversalOfId() != null);
        lifecycle.submit(run, comment);
        DepreciationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì khóa thẻ, cộng (phiếu đảo: trừ) hao mòn lũy kế, ghi bút toán và chuyển {@code POSTED} trong
     * cùng transaction. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp (ADR 0023).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DEPRECIATION_STALE}, các lỗi của khung chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.depreciation:approve')")
    @Transactional
    public DepreciationRun approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        DepreciationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        boolean reversal = run.getReversalOfId() != null;
        if (reversal) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(run, comment, exceptionReason);
        DepreciationRun saved = runs.saveAndFlush(run);
        if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa của AccountingLocks: cây tài khoản (chia sẻ) trước khi khóa các thẻ, rồi mới ghi sổ.
            locks.shared(AccountingLocks.ACCOUNT_TREE);
            loaded(saved);
            Map<UUID, FixedAsset> locked = lockedAssets(saved);
            requireFresh(saved, locked);
            for (DepreciationRunLine line : saved.sortedLines()) {
                FixedAsset asset = Objects.requireNonNull(locked.get(line.getFixedAssetId()), "asset");
                if (reversal) {
                    asset.removeDepreciation(line.getAmount());
                } else {
                    asset.addDepreciation(line.getAmount());
                }
            }
            assets.flush();
            ledger.post(posting(saved));
            lifecycle.markPosted(saved);
            saved = runs.saveAndFlush(saved);
            for (UUID assetId : locked.keySet()) {
                platform.notifyChange(FixedAssetService.TOPIC, assetId);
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
    @PreAuthorize("hasAuthority('accounting.depreciation:approve')")
    @Transactional
    public DepreciationRun returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        DepreciationRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        lifecycle.returnToDraft(run, comment);
        DepreciationRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ: cùng dòng, ngày {@code docDate} (mặc định hôm nay). Ghi sổ phiếu đảo thì bút toán
     * đổi bên và hao mòn lũy kế của các thẻ trở về như trước lần chạy.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.depreciation:create')")
    @Transactional
    public DepreciationRun reverse(UUID id, @Nullable LocalDate docDate, @Nullable String description) {
        DepreciationRun original = runs.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ khấu hao đã ghi sổ.");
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
                ? "Đảo chứng từ khấu hao " + original.getDocNo()
                : description.strip();
        DepreciationRun saved = runs.saveAndFlush(
                DepreciationRun.reversalOf(original, docDate == null ? LocalDate.now(clock) : docDate, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('accounting.depreciation:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Khấu hao của mọi thẻ đến hạn trong tháng, theo mã thẻ; rỗng thì báo lỗi. */
    private List<DepreciationRunLine.Content> compute(YearMonth period) {
        List<DepreciationRunLine.Content> lines = new ArrayList<>();
        for (FixedAsset asset : assets.findActiveOrderByCode()) {
            BigDecimal amount = asset.depreciationFor(period);
            if (amount.signum() > 0) {
                lines.add(new DepreciationRunLine.Content(
                        asset.requireId(),
                        amount,
                        asset.getAccumulatedDepreciation(),
                        asset.getExpenseAccount(),
                        asset.getAccumulatedAccount(),
                        asset.getOrgUnitId()));
            }
        }
        if (lines.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.DEPRECIATION_INVALID,
                    "Không có thẻ tài sản cố định nào đến hạn khấu hao trong tháng " + period.getMonthValue() + "/"
                            + period.getYear() + ".");
        }
        return lines;
    }

    private Map<UUID, FixedAsset> assetsById(DepreciationRun run) {
        Set<UUID> ids = run.sortedLines().stream()
                .map(DepreciationRunLine::getFixedAssetId)
                .collect(Collectors.toSet());
        Map<UUID, FixedAsset> byId = new HashMap<>();
        assets.findAllById(ids).forEach(asset -> byId.put(asset.requireId(), asset));
        return byId;
    }

    /** Khóa {@code FOR UPDATE} các thẻ của chứng từ (theo id) rồi trả theo id. */
    private Map<UUID, FixedAsset> lockedAssets(DepreciationRun run) {
        Set<UUID> ids = run.sortedLines().stream()
                .map(DepreciationRunLine::getFixedAssetId)
                .collect(Collectors.toSet());
        Map<UUID, FixedAsset> byId = new TreeMap<>();
        for (FixedAsset asset : assets.findAllForUpdate(ids)) {
            byId.put(asset.requireId(), asset);
        }
        return byId;
    }

    /** Thẻ của mọi dòng phải còn đúng hao mòn lũy kế lúc tính. */
    private static void requireFresh(DepreciationRun run, Map<UUID, FixedAsset> byId) {
        List<FieldViolation> violations = new ArrayList<>();
        for (DepreciationRunLine line : run.sortedLines()) {
            FixedAsset asset = byId.get(line.getFixedAssetId());
            if (asset == null) {
                violations.add(
                        new FieldViolation("lines[" + (line.getLineNo() - 1) + "]", "Không còn thẻ tài sản cố định."));
            } else if (asset.getStatus() == FixedAssetStatus.CANCELLED) {
                violations.add(new FieldViolation(
                        "lines[" + (line.getLineNo() - 1) + "]",
                        "Thẻ " + asset.getCode() + " đã hủy vì hóa đơn mua hoặc chứng từ ghi tăng bị đảo."));
            } else if (asset.getStatus() == FixedAssetStatus.DISPOSED) {
                violations.add(new FieldViolation(
                        "lines[" + (line.getLineNo() - 1) + "]",
                        "Thẻ " + asset.getCode() + " đã ghi giảm ngày " + asset.getDisposedOn()
                                + "; muốn đảo khấu hao thì đảo chứng từ ghi giảm trước."));
            } else if (asset.getAccumulatedDepreciation().compareTo(line.getAccumulatedBefore()) != 0) {
                violations.add(new FieldViolation(
                        "lines[" + (line.getLineNo() - 1) + "]",
                        "Hao mòn lũy kế của thẻ " + asset.getCode() + " là "
                                + asset.getAccumulatedDepreciation().toPlainString() + ", khác "
                                + line.getAccumulatedBefore().toPlainString() + " lúc tính."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.DEPRECIATION_STALE,
                    "Thẻ tài sản đã đổi so với lúc tính chứng từ khấu hao; tính lại rồi trình duyệt lại.",
                    violations);
        }
    }

    /**
     * Dòng bút toán theo thứ tự cố định: Nợ chi phí gộp theo (tài khoản, bộ phận), rồi Có hao mòn gộp theo tài khoản; phiếu đảo
     * đổi bên. Thứ tự và cách gộp giống nhau ở chứng từ gốc và phiếu đảo nên bút toán đảo là ảnh đổi bên đúng của bút toán gốc.
     */
    private static List<LedgerLine> ledgerLines(DepreciationRun run) {
        Map<String, BigDecimal> expense = new TreeMap<>();
        Map<String, UUID> expenseUnit = new HashMap<>();
        Map<String, BigDecimal> accumulated = new TreeMap<>();
        for (DepreciationRunLine line : run.sortedLines()) {
            String key = line.getExpenseAccount() + "|" + line.getOrgUnitId();
            expense.merge(key, line.getAmount(), BigDecimal::add);
            expenseUnit.put(key, line.getOrgUnitId());
            accumulated.merge(line.getAccumulatedAccount(), line.getAmount(), BigDecimal::add);
        }
        boolean reversal = run.getReversalOfId() != null;
        String text = run.getDescription();
        List<LedgerLine> lines = new ArrayList<>();
        expense.forEach((key, amount) -> lines.add(new LedgerLine(
                key.substring(0, key.indexOf('|')), amount, BigDecimal.ZERO, text, null, null, expenseUnit.get(key))));
        accumulated.forEach((account, amount) ->
                lines.add(new LedgerLine(account, BigDecimal.ZERO, amount, text, null, null, null)));
        return reversal ? lines.stream().map(LedgerLine::reversed).toList() : lines;
    }

    private LedgerPosting posting(DepreciationRun run) {
        UUID reversalOfEntry = null;
        UUID original = run.getReversalOfId();
        if (original != null) {
            reversalOfEntry = ledger.manualEntryOf(DepreciationRun.DOCUMENT_TYPE, original)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ khấu hao gốc " + original + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                run.getOrgUnitId(),
                run.getDocDate(),
                LedgerSource.MANUAL,
                DepreciationRun.DOCUMENT_TYPE,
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
                    "Tháng khấu hao không hợp lệ.",
                    List.of(new FieldViolation("month", "Tháng từ 1 đến 12, năm từ 2000 đến 2999.")));
        }
        return YearMonth.of(year, month);
    }

    private static void requireDraft(DepreciationRun run, String message) {
        if (run.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, message);
        }
    }

    private DepreciationRun find(UUID id) {
        return runs.findById(id).orElseThrow(() -> notFound(id));
    }

    private static DepreciationRun loaded(DepreciationRun run) {
        run.sortedLines();
        return run;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ khấu hao " + id);
    }
}
