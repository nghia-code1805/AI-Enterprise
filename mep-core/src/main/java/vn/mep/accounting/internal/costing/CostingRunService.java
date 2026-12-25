package vn.mep.accounting.internal.costing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
import vn.mep.accounting.internal.posting.InventoryPostings;
import vn.mep.hr.HrApi;
import vn.mep.inventory.InventoryApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.StepUp;

/**
 * Chứng từ giá thành của một tháng (mục 7, ADR 0052, thiết kế GĐ 3 mục 9): lập, sửa phần nhập tay, tính lại, xóa nháp, trình, lập phiếu
 * đảo ({@code accounting.costing:create}), trả về, duyệt ({@code :approve}), xem ({@code :read}, nhạy cảm).
 * <ul>
 *   <li>Tháng phải đã kết thúc, đúng thứ tự: tháng trước đã chốt giá thành hoặc không có gì để chốt, tháng sau chưa có chứng từ. Mỗi
 *       tháng một chứng từ còn hiệu lực.</li>
 *   <li>Mọi sự kiện đụng kho và chi phí sản xuất tới cuối tháng phải đã vào sổ cái và không còn bảng lương chưa duyệt, nếu không giá thành
 *       thiếu chi phí.</li>
 *   <li>Số không tính được thì báo mọi lỗi một lần ({@code COSTING_INVALID}); lúc trình, số tính lại phải trùng chứng từ, nếu không
 *       {@code COSTING_STALE}.</li>
 *   <li>Duyệt đủ cấp thì tính lại dưới khóa, đưa chênh lệch vào giá trị tồn, ghi bút toán MFG-CLOSE rồi {@code POSTED} trong cùng
 *       transaction. Hàng đã rời kho sau cuối tháng có bút toán thứ hai ở ngày duyệt.</li>
 *   <li>Chỉ đảo được tháng chốt gần nhất; duyệt phiếu đảo cần đăng nhập hai lớp.</li>
 * </ul>
 */
@Service
public class CostingRunService {

    static final String TOPIC = "acc.costing_run";

    /** Khóa advisory theo tenant: các thao tác lập chứng từ giá thành xếp hàng. */
    private static final String RUN_LOCK = "acc.costing_run";

    private static final int MIN_REASON = 10;
    private static final int MAX_REASON = 500;
    private static final int MAX_ACCOUNT = 20;

    private final CostingRunRepository runs;
    private final CostingInputs inputs;
    private final CostingLedgerReader ledgerReader;
    private final CostingMonths months;
    private final CostingJournal journal;
    private final CostingLateVariances lateVariances;
    private final CostingDateGuard dates;
    private final InventoryApi inventory;
    private final HrApi hr;
    private final InventoryPostings postings;
    private final GeneralLedger ledger;
    private final DocumentLifecycle lifecycle;
    private final AccountingLocks locks;
    private final StepUp stepUp;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final Clock clock;

    CostingRunService(
            CostingRunRepository runs,
            CostingInputs inputs,
            CostingLedgerReader ledgerReader,
            CostingMonths months,
            CostingJournal journal,
            CostingLateVariances lateVariances,
            CostingDateGuard dates,
            InventoryApi inventory,
            HrApi hr,
            InventoryPostings postings,
            GeneralLedger ledger,
            DocumentLifecycle lifecycle,
            AccountingLocks locks,
            StepUp stepUp,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            Clock clock) {
        this.runs = runs;
        this.inputs = inputs;
        this.ledgerReader = ledgerReader;
        this.months = months;
        this.journal = journal;
        this.lateVariances = lateVariances;
        this.dates = dates;
        this.inventory = inventory;
        this.hr = hr;
        this.postings = postings;
        this.ledger = ledger;
        this.lifecycle = lifecycle;
        this.locks = locks;
        this.stepUp = stepUp;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.clock = clock;
    }

    /** Phần người lập nhập. */
    public record Draft(
            WipMethod wipMethod,
            @Nullable String description,
            List<CostingExclusion.Entry> exclusions,
            List<CostingWipOverride.Entry> wipOverrides) {}

    /**
     * Chứng từ kèm bảng giá thành và phần nhập tay.
     *
     * @param unitsWithoutPayroll pháp nhân có người có hợp đồng mà chưa lập bảng lương của tháng; trống khi chứng từ đã ghi sổ
     */
    record Detail(
            CostingRun run,
            List<Costing.Sheet> sheets,
            List<CostingExclusion.Entry> exclusions,
            List<CostingWipOverride.Entry> wipOverrides,
            List<UUID> unitsWithoutPayroll) {}

    /**
     * Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.costing:read')")
    @Transactional(readOnly = true)
    public Page<CostingRun> page(LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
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

    @PreAuthorize("hasAuthority('accounting.costing:read')")
    @Transactional(readOnly = true)
    Detail get(UUID id) {
        CostingRun run = find(id);
        return new Detail(
                run,
                run.sheets(),
                run.exclusions(),
                run.wipOverrides(),
                run.getStatus() == DocumentStatus.POSTED || run.getReversalOfId() != null
                        ? List.of()
                        : hr.unitsWithoutPayroll(run.period()));
    }

    @PreAuthorize("hasAuthority('accounting.costing:read')")
    @Transactional(readOnly = true)
    List<Costing.Allocation> allocations(UUID id) {
        return find(id).allocations();
    }

    @PreAuthorize("hasAuthority('accounting.costing:read')")
    @Transactional(readOnly = true)
    List<Costing.Variance> variances(UUID id) {
        return find(id).variances();
    }

    @PreAuthorize("hasAuthority('accounting.costing:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /**
     * Lập chứng từ nháp cho tháng {@code year}/{@code month} và tính giá thành.
     *
     * @throws BusinessException {@code VALIDATION}, {@code COSTING_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public CostingRun create(UUID orgUnitId, int year, int month, Draft draft) {
        YearMonth period = YearMonth.of(year, month);
        requireWellFormed(draft);
        if (!orgUnits.existsActive(orgUnitId)) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Đơn vị lập chứng từ không hợp lệ.",
                    List.of(new FieldViolation("orgUnitId", "Đơn vị không có hoặc đã ngừng dùng.")));
        }
        locks.exclusive(RUN_LOCK);
        if (runs.countEffective(period.atDay(1), period.atEndOfMonth(), DocumentStatus.POSTED) > 0) {
            throw invalid(period, "đã có chứng từ giá thành còn hiệu lực.");
        }
        requireComputable(period);
        CostingRun run = new CostingRun(orgUnitId, period, draft.wipMethod(), description(period, draft));
        run.changeInputs(draft.wipMethod(), description(period, draft), draft.exclusions(), draft.wipOverrides());
        run.replaceResult(compute(run).result());
        return saved(run);
    }

    /**
     * Thay phần nhập tay của chứng từ nháp rồi tính lại.
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code COSTING_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public CostingRun update(UUID id, long expectedVersion, Draft draft) {
        requireWellFormed(draft);
        CostingRun run = draftForEdit(id, expectedVersion);
        run.changeInputs(draft.wipMethod(), description(run.period(), draft), draft.exclusions(), draft.wipOverrides());
        requireComputable(run.period());
        run.replaceResult(compute(run).result());
        return saved(run);
    }

    /**
     * Tính lại chứng từ nháp theo số liệu hiện tại, giữ phần nhập tay.
     *
     * @throws BusinessException {@code CONFLICT}, {@code COSTING_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public CostingRun recalculate(UUID id, long expectedVersion) {
        CostingRun run = draftForEdit(id, expectedVersion);
        requireComputable(run.period());
        run.replaceResult(compute(run).result());
        return saved(run);
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        CostingRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        requireDraft(run);
        runs.delete(run);
        runs.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm lại điều kiện của tháng và số tính lại phải trùng chứng từ. Phiếu đảo chỉ cần tháng đó còn là tháng chốt gần nhất.
     *
     * @throws BusinessException {@code COSTING_STALE}, {@code COSTING_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public CostingRun submit(UUID id, @Nullable String comment) {
        CostingRun run = find(id);
        requireDraft(run);
        if (run.getReversalOfId() != null) {
            requireLatest(run.period());
        } else {
            requireComputable(run.period());
            requireFresh(run);
        }
        lifecycle.submit(run, comment);
        return saved(run);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì ghi sổ trong cùng transaction: chứng từ thường tính lại dưới khóa, phiếu đảo ghi ảnh ngược của bút
     * toán gốc. Duyệt phiếu đảo đòi đăng nhập hai lớp ở mỗi cấp (ADR 0023).
     *
     * @throws BusinessException {@code CONFLICT}, {@code COSTING_STALE}, {@code COSTING_INVALID}, các lỗi của khung chứng từ và sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.costing:approve')")
    @Transactional
    public CostingRun approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        CostingRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        if (run.getReversalOfId() != null) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(run, comment, exceptionReason);
        CostingRun saved = runs.saveAndFlush(run);
        if (status == DocumentStatus.APPROVED) {
            // Thứ tự khóa: ngày chốt (chờ mọi lần ghi sổ kho đang chạy), cây tài khoản, khóa xếp hàng chứng từ giá
            // thành, rồi dòng tồn.
            dates.lockForCosting();
            locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            locks.exclusive(RUN_LOCK);
            post(saved);
            lifecycle.markPosted(saved);
            saved = runs.saveAndFlush(saved);
        }
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ, cùng ngày cuối tháng. Ghi sổ phiếu đảo trả 621, 622, 627 và giá tạm của hàng tồn về như
     * trước khi chốt, rồi tháng đó tính lại được.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}, {@code COSTING_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public CostingRun reverse(UUID id, @Nullable String description) {
        CostingRun original = runs.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ giá thành đã ghi sổ.");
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
        locks.exclusive(RUN_LOCK);
        requireLatest(original.period());
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ giá thành " + original.getDocNo()
                : description.strip();
        return saved(CostingRun.reversalOf(original, text));
    }

    /**
     * Trả chứng từ đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.costing:approve')")
    @Transactional
    public CostingRun returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        CostingRun run = find(id);
        ETags.requireVersion(run, expectedVersion);
        lifecycle.returnToDraft(run, comment);
        return saved(run);
    }

    /** Ghi bút toán của tháng, chênh lệch vào giá trị tồn và phần chuyển tiếp của hàng đã rời kho; người gọi đang giữ đủ khóa. */
    private void post(CostingRun run) {
        LocalDate monthEnd = run.getDocDate();
        LocalDate today = LocalDate.now(clock);
        UUID original = run.getReversalOfId();
        if (original == null) {
            requireComputable(run.period());
            Computed now = requireFresh(run);
            post(
                    run,
                    LedgerSource.COSTING,
                    monthEnd,
                    null,
                    journal.monthEnd(now.input(), now.result(), monthEnd, run.getDescription()));
        } else {
            requireLatest(run.period());
            // Tháng không có số nào phải ghi thì chứng từ gốc không có bút toán để đảo.
            ledger.entryOf(LedgerSource.COSTING, CostingRun.DOCUMENT_TYPE, original)
                    .ifPresent(entry -> post(
                            run,
                            LedgerSource.COSTING,
                            monthEnd,
                            entry,
                            ledgerReader.linesOf(entry).stream()
                                    .map(LedgerLine::reversed)
                                    .toList()));
        }
        Map<UUID, BigDecimal> produced = new HashMap<>();
        run.sheets()
                .forEach(sheet ->
                        produced.merge(sheet.itemId(), sheet.received().max(BigDecimal.ZERO), BigDecimal::add));
        List<InventoryApi.ProductionVariance> parts = new ArrayList<>();
        for (Costing.Variance part : run.variances()) {
            UUID warehouse = part.warehouseId();
            if (warehouse != null) {
                parts.add(new InventoryApi.ProductionVariance(
                        part.itemId(),
                        warehouse,
                        part.quantity(),
                        Objects.requireNonNull(produced.get(part.itemId())),
                        original == null ? part.amount() : part.amount().negate()));
            }
        }
        List<InventoryApi.VarianceMoved> moved =
                inventory.applyProductionVariance(CostingRun.DOCUMENT_TYPE, run.requireId(), monthEnd, today, parts);
        List<CostingJournal.LateVariance> late = journal.lateVariances(moved, today);
        post(run, LedgerSource.COSTING_LATE, today, null, journal.late(late, today, run.getDescription()));
        lateVariances.record(run.requireId(), today, late);
    }

    private void post(
            CostingRun run,
            LedgerSource source,
            LocalDate date,
            @Nullable UUID reversalOfEntry,
            List<LedgerLine> lines) {
        if (!lines.isEmpty()) {
            ledger.post(new LedgerPosting(
                    run.getOrgUnitId(),
                    date,
                    source,
                    CostingRun.DOCUMENT_TYPE,
                    run.requireId(),
                    run.getDocNo(),
                    null,
                    reversalOfEntry,
                    run.getDescription(),
                    lines));
        }
    }

    /** Chỉ đảo tháng chốt gần nhất: tháng sau đã tính từ dở dang và giá của tháng này. */
    private void requireLatest(YearMonth period) {
        if (runs.countEffectiveAfter(period.atEndOfMonth(), DocumentStatus.POSTED) > 0) {
            throw invalid(
                    period, "không đảo được vì tháng sau đã có chứng từ giá thành; đảo hoặc xóa chứng từ đó trước.");
        }
    }

    /** Số liệu đầu vào và kết quả tính từ nó. */
    private record Computed(Costing.Input input, Costing.Result result) {}

    private Computed compute(CostingRun run) {
        YearMonth period = run.period();
        Costing.Input input = inputs.read(period, run.getWipMethod(), run.exclusions(), run.wipOverrides());
        Costing.Result result = Costing.calculate(input);
        if (!result.problems().isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.COSTING_INVALID,
                    "Chưa tính được giá thành tháng " + label(period) + ".",
                    result.problems());
        }
        if (result.sheets().isEmpty() && result.excluded().signum() == 0) {
            throw invalid(period, "không có chi phí sản xuất hay sản phẩm nhập kho nào để tính giá thành.");
        }
        return new Computed(input, result);
    }

    private Computed requireFresh(CostingRun run) {
        Computed computed = compute(run);
        Costing.Result now = computed.result();
        if (now.sameFiguresAs(run.sheets(), run.allocations(), run.variances())
                && now.excluded().compareTo(run.getTotalExcluded()) == 0) {
            return computed;
        }
        BigDecimal total = now.sheets().stream().map(Costing.Sheet::totalCost).reduce(BigDecimal.ZERO, BigDecimal::add);
        throw new BusinessException(
                AccountingErrorCode.COSTING_STALE,
                "Chi phí, sản lượng hoặc tồn kho của tháng đã đổi so với lúc tính giá thành; tính lại rồi trình duyệt lại.",
                List.of(new FieldViolation(
                        "sheets",
                        "Tổng giá thành tính lại là " + total.toPlainString() + ", chứng từ ghi "
                                + run.getTotalCost().toPlainString() + ".")));
    }

    /** Điều kiện của tháng, kiểm ở mọi lần tính. */
    private void requireComputable(YearMonth period) {
        LocalDate end = period.atEndOfMonth();
        if (!LocalDate.now(clock).isAfter(end)) {
            throw invalid(period, "chưa kết thúc.");
        }
        if (runs.countEffectiveAfter(end, DocumentStatus.POSTED) > 0) {
            throw invalid(
                    period,
                    "không tính lại được vì tháng sau đã có chứng từ giá thành; đảo hoặc xóa chứng từ đó trước.");
        }
        requirePreviousCosted(period);
        long payrolls = hr.unapprovedPayrolls(LocalDate.EPOCH, end);
        if (payrolls > 0) {
            throw invalid(period, "còn " + payrolls + " bảng lương chưa duyệt xong nên thiếu chi phí nhân công.");
        }
        InventoryPostings.Unposted unposted = postings.unpostedCosts(end);
        if (unposted.waiting() > 0 || unposted.errors() > 0) {
            throw invalid(
                    period,
                    "còn sự kiện kho, sản xuất, lương chưa vào sổ cái: " + unposted.waiting() + " đang chờ, "
                            + unposted.errors() + " lỗi ở hàng đợi hạch toán.");
        }
    }

    /**
     * Tháng trước đã chốt, hoặc từ lần chốt gần nhất (chưa chốt lần nào thì từ bút toán chi phí đầu tiên) tới hết tháng trước không có
     * gì để chốt: không nhập sản phẩm, không có lệnh đóng còn dở dang, 621, 622, 627 bằng 0.
     */
    private void requirePreviousCosted(YearMonth period) {
        LocalDate start = period.atDay(1);
        Optional<LocalDate> last = runs.lastPostedBefore(start, DocumentStatus.POSTED);
        Optional<YearMonth> first = last.map(date -> YearMonth.from(date).plusMonths(1))
                .or(() -> ledgerReader.firstCostDate().map(YearMonth::from));
        if (first.isEmpty()) {
            return;
        }
        for (YearMonth month = first.get(); month.isBefore(period); month = month.plusMonths(1)) {
            if (months.needsCosting(month)) {
                throw invalid(period, "chưa tính được vì tháng " + label(month) + " chưa chốt giá thành.");
            }
        }
    }

    /** Kiểm dạng của phần nhập tay; có đủ chi phí để loại hay không thì {@link Costing} kiểm. */
    private static void requireWellFormed(Draft draft) {
        List<FieldViolation> violations = new ArrayList<>();
        Set<List<Object>> seen = new HashSet<>();
        for (int i = 0; i < draft.exclusions().size(); i++) {
            CostingExclusion.Entry entry = draft.exclusions().get(i);
            String at = "exclusions[" + i + "]";
            UUID owner = entry.orderId() != null ? entry.orderId() : entry.orgUnitId();
            String account = entry.accountCode();
            if (owner == null || (entry.orderId() != null && entry.orgUnitId() != null)) {
                violations.add(new FieldViolation(at, "Chọn đúng một: lệnh sản xuất hoặc đơn vị."));
            } else if (!seen.add(List.of(owner, account))) {
                violations.add(new FieldViolation(at, "Trùng với dòng trước cùng tài khoản; gộp thành một dòng."));
            }
            boolean wip = account.startsWith(Costing.WIP_ACCOUNT) && entry.orderId() != null;
            if (account.length() > MAX_ACCOUNT
                    || (!wip && CostElement.of(account).isEmpty())) {
                violations.add(new FieldViolation(
                        at + ".accountCode", "Tài khoản phải thuộc 621, 622, 627, hoặc 154 với dòng của một lệnh."));
            }
            if (entry.amount().signum() <= 0) {
                violations.add(new FieldViolation(at + ".amount", "Số tiền phải lớn hơn 0."));
            }
            requireReason(at, entry.reason(), violations);
        }
        Set<UUID> orders = new HashSet<>();
        for (int i = 0; i < draft.wipOverrides().size(); i++) {
            CostingWipOverride.Entry entry = draft.wipOverrides().get(i);
            String at = "wipOverrides[" + i + "]";
            BigDecimal quantity = entry.wipQuantity();
            BigDecimal material = entry.materialAmount();
            if ((quantity == null) == (material == null)) {
                violations.add(new FieldViolation(at, "Nhập đúng một: số lượng dở dang hoặc tiền nguyên vật liệu."));
            }
            if ((quantity != null && quantity.signum() < 0) || (material != null && material.signum() < 0)) {
                violations.add(new FieldViolation(at, "Dở dang không được âm."));
            }
            if (!orders.add(entry.orderId())) {
                violations.add(new FieldViolation(at + ".productionOrderId", "Lệnh đã có ở dòng trước."));
            }
            requireReason(at, entry.reason(), violations);
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Phần nhập tay không hợp lệ.", violations);
        }
    }

    private static void requireReason(String at, String reason, List<FieldViolation> violations) {
        if (reason.length() < MIN_REASON || reason.length() > MAX_REASON) {
            violations.add(
                    new FieldViolation(at + ".reason", "Lý do từ " + MIN_REASON + " đến " + MAX_REASON + " ký tự."));
        }
    }

    private static String description(YearMonth period, Draft draft) {
        String text = draft.description();
        return text == null || text.isBlank() ? "Tính giá thành tháng " + label(period) : text.strip();
    }

    private static String label(YearMonth month) {
        return month.getMonthValue() + "/" + month.getYear();
    }

    private static BusinessException invalid(YearMonth period, String reason) {
        return new BusinessException(AccountingErrorCode.COSTING_INVALID, "Tháng " + label(period) + " " + reason);
    }

    private CostingRun draftForEdit(UUID id, long expectedVersion) {
        CostingRun run = runs.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(run, expectedVersion + 1);
        requireDraft(run);
        if (run.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa hay tính lại được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        return run;
    }

    private static void requireDraft(CostingRun run) {
        if (run.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chứng từ giá thành không còn là nháp.");
        }
    }

    private CostingRun saved(CostingRun run) {
        CostingRun saved = runs.saveAndFlush(run);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private CostingRun find(UUID id) {
        return runs.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ giá thành " + id);
    }
}
