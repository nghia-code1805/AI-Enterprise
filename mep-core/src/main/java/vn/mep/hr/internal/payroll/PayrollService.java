package vn.mep.hr.internal.payroll;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.hr.internal.PayrollMonths;
import vn.mep.hr.internal.PayrollPayments;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.paycomponent.PayAppliesTo;
import vn.mep.hr.internal.paycomponent.PayComponents;
import vn.mep.hr.internal.paycomponent.PayRule;
import vn.mep.hr.internal.paycomponent.SystemPayComponent;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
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
import vn.mep.platform.kernel.StockDateGuard;

/**
 * Bảng lương tháng (ADR 0058, thiết kế GĐ 4 mục 7): lập, nhập số của tháng, yêu cầu tính, trình, duyệt. Phép tính chạy ở core-worker
 * ({@link PayrollRunner}); kết quả đọc ở {@link PayslipQueries}. Lúc trình và mỗi lần duyệt, số liệu nguồn phải còn đúng như lúc tính. Duyệt đủ cấp thì phát
 * sự kiện hạch toán ({@link PayrollPosting}); sai thì lập phiếu đảo, ghi sổ phiếu đảo xong thì lập được bảng lương mới cho tháng. Mọi thao tác ghi kiểm phạm vi
 * theo pháp nhân.
 */
@Service
public class PayrollService {

    static final String TOPIC = "hr.payroll";

    static final String CREATE = "hr.payroll:create";
    static final String UPDATE = "hr.payroll:update";
    private static final String APPROVE = "hr.payroll:approve";

    /** Yêu cầu tính chưa xong sau chừng này coi như hỏng: yêu cầu sau thay nó. */
    private static final Duration STALE_AFTER = Duration.ofMinutes(15);

    /** Ngày trả mặc định của tháng sau. */
    private static final int DEFAULT_PAY_DAY = 5;

    private static final int MAX_VIOLATIONS = 200;
    private static final BigDecimal MAX_AMOUNT = BigDecimal.TEN.pow(15);

    private final PayrollRepository payrolls;
    private final PayrollSources sources;
    private final PayComponents components;
    private final StaffDirectory staff;
    private final PayrollMonths months;
    private final PayrollPayments payments;
    private final HrLocks locks;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final PayrollPosting posting;
    private final StockDateGuard dates;
    private final EntityManager entityManager;
    private final JdbcClient jdbc;
    private final Clock clock;

    PayrollService(
            PayrollRepository payrolls,
            PayrollSources sources,
            PayComponents components,
            StaffDirectory staff,
            PayrollMonths months,
            PayrollPayments payments,
            HrLocks locks,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            PayrollPosting posting,
            StockDateGuard dates,
            EntityManager entityManager,
            JdbcClient jdbc,
            Clock clock) {
        this.payrolls = payrolls;
        this.sources = sources;
        this.components = components;
        this.staff = staff;
        this.months = months;
        this.payments = payments;
        this.locks = locks;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.posting = posting;
        this.dates = dates;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Số nhập tay của một bảng lương. */
    public record Entries(
            Payroll payroll, List<PayrollInput.Content> inputs, List<PayrollOverride.Content> overrides) {}

    /** Lỗi của một dòng trong danh sách nhập. */
    record InputProblem(int index, String field, String message) {}

    @PreAuthorize("hasAuthority('hr.payroll:read')")
    @Transactional(readOnly = true)
    public Page<Payroll> page(
            YearMonth from,
            YearMonth to,
            @Nullable UUID orgUnitId,
            @Nullable DocumentStatus status,
            Pageable pageable) {
        return payrolls.search(from.atDay(1), to.atDay(1), orgUnitId, status, pageable);
    }

    @PreAuthorize("hasAuthority('hr.payroll:read')")
    @Transactional(readOnly = true)
    public Payroll get(UUID id) {
        return find(id);
    }

    /**
     * Lập bảng lương nháp.
     *
     * @param payDate ngày trả dự kiến, quyết định tháng tính thuế; trống là mùng 5 tháng sau
     * @throws BusinessException {@code PAYROLL_INVALID}, {@code PAYROLL_DUPLICATE}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('hr.payroll:create')")
    @Transactional
    public Payroll create(UUID orgUnitId, YearMonth month, @Nullable LocalDate payDate, @Nullable String note) {
        requireScope(CREATE, orgUnitId);
        boolean legalEntity = orgUnits.existsActive(orgUnitId)
                && masterData
                        .legalEntityOf(orgUnitId)
                        .map(LegalEntityInfo::orgUnitId)
                        .filter(orgUnitId::equals)
                        .isPresent();
        if (!legalEntity) {
            throw invalid("orgUnitId", "Bảng lương lập cho một pháp nhân đang dùng.");
        }
        LocalDate date = payDate == null ? month.plusMonths(1).atDay(DEFAULT_PAY_DAY) : payDate;
        requirePayDate(month, date);
        locks.lock(TOPIC);
        if (!payrolls.effectiveIds(orgUnitId, month.atDay(1)).isEmpty()) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_DUPLICATE, "Pháp nhân đã có bảng lương của tháng " + month + ".");
        }
        return saved(new Payroll(new Payroll.Header(orgUnitId, month, date, note)));
    }

    /** Sửa ngày trả và ghi chú của bản nháp. Đổi ngày trả thì phải tính lại trước khi trình. */
    @PreAuthorize("hasAuthority('hr.payroll:create')")
    @Transactional
    public Payroll update(UUID id, long expectedVersion, LocalDate payDate, @Nullable String note) {
        Payroll payroll = editable(draft(id, expectedVersion, CREATE));
        requirePayDate(payroll.getMonth(), payDate);
        payroll.change(payDate, note);
        return saved(payroll);
    }

    @PreAuthorize("hasAuthority('hr.payroll:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Payroll payroll = draft(id, expectedVersion, CREATE);
        for (String table : PayrollRunner.RESULT_TABLES) {
            jdbc.sql("delete from hr." + table + " where payroll_id = :id")
                    .param("id", id)
                    .update();
        }
        payrolls.delete(payroll);
        payrolls.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Số nhập tay của tháng. */
    @PreAuthorize("hasAuthority('hr.payroll:read') and hasAuthority('hr.salary:read')")
    @Transactional(readOnly = true)
    public Entries entries(UUID id) {
        Payroll payroll = find(id);
        return new Entries(payroll, payroll.inputs(), payroll.overrides());
    }

    /**
     * Thay cả bộ số nhập tay của tháng.
     *
     * @throws BusinessException {@code PAYROLL_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('hr.payroll:update') and hasAuthority('hr.salary:read')")
    @Transactional
    public Payroll replaceInputs(UUID id, long expectedVersion, List<PayrollInput.Content> inputs) {
        Payroll payroll = draftForLines(id);
        ETags.requireVersion(payroll, expectedVersion + 1);
        requireNone("inputs", problems(payroll.getMonth(), inputs));
        payroll.replaceInputs(inputs);
        return saved(payroll);
    }

    /** Thay cả bộ người được đổi việc đóng bảo hiểm hoặc hoãn trừ tạm ứng trong tháng. */
    @PreAuthorize("hasAuthority('hr.payroll:update') and hasAuthority('hr.salary:read')")
    @Transactional
    public Payroll replaceOverrides(UUID id, long expectedVersion, List<PayrollOverride.Content> overrides) {
        Payroll payroll = draftForLines(id);
        ETags.requireVersion(payroll, expectedVersion + 1);
        List<InputProblem> problems = new ArrayList<>();
        Set<UUID> known = known(
                overrides.stream().map(PayrollOverride.Content::employeeId).toList());
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < overrides.size(); i++) {
            UUID employee = overrides.get(i).employeeId();
            if (!known.contains(employee)) {
                problems.add(new InputProblem(i, "employeeId", "Không có nhân viên này."));
            } else if (!seen.add(employee)) {
                problems.add(new InputProblem(i, "employeeId", "Một người một dòng."));
            }
            if (overrides.get(i).contribute() == null && !overrides.get(i).deferAdvance()) {
                problems.add(new InputProblem(i, "contribute", "Nêu việc đóng bảo hiểm hoặc hoãn trừ tạm ứng."));
            }
        }
        requireNone("overrides", problems);
        payroll.replaceOverrides(overrides);
        return saved(payroll);
    }

    /**
     * Yêu cầu core-worker tính hoặc tính lại. Thiếu tham số pháp lý thì báo ngay ở đây thay vì để worker hỏng.
     *
     * @throws BusinessException {@code PAYROLL_CALCULATING}, {@code LEGAL_PARAM_NOT_FOUND}
     */
    @PreAuthorize("hasAuthority('hr.payroll:update')")
    @Transactional
    public Payroll calculate(UUID id, long expectedVersion) {
        Payroll payroll = editable(draft(id, expectedVersion, UPDATE));
        Instant now = clock.instant();
        Instant requestedAt = payroll.getCalcRequestedAt();
        if (payroll.getCalcStatus() == Payroll.CalcStatus.REQUESTED
                && requestedAt != null
                && requestedAt.plus(STALE_AFTER).isAfter(now)) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_CALCULATING, "Bảng lương đang được tính, chờ xong rồi tính lại.");
        }
        sources.setup(payroll.getMonth(), payroll.getPayDate());
        int requestNo = payroll.requestCalculation(now);
        Payroll saved = saved(payroll);
        platform.publish(
                PayrollCalculationRequested.EVENT_TYPE, TOPIC, id, new PayrollCalculationRequested(id, requestNo));
        return saved;
    }

    /** @throws BusinessException {@code PAYROLL_INVALID} khi chưa tính xong hoặc còn lỗi, {@code PAYROLL_STALE} */
    @PreAuthorize("hasAuthority('hr.payroll:create')")
    @Transactional
    public Payroll submit(UUID id, @Nullable String comment) {
        Payroll payroll = locked(id);
        requireScope(CREATE, payroll.getOrgUnitId());
        if (payroll.getStatus() == DocumentStatus.DRAFT && !payroll.isReversal()) {
            if (payroll.getCalcStatus() != Payroll.CalcStatus.DONE) {
                throw invalid("calcStatus", "Tính bảng lương xong rồi mới trình.");
            }
            PayrollTotals result = payroll.getResult();
            if (result.getHeadcount() == 0) {
                throw invalid("headcount", "Bảng lương không có người nào.");
            }
            if (result.getErrorCount() > 0) {
                throw invalid("errorCount", "Còn " + result.getErrorCount() + " lỗi phải xử lý rồi tính lại.");
            }
            requireFresh(payroll);
        }
        lifecycle.submit(payroll, comment);
        return saved(payroll);
    }

    /**
     * Duyệt một cấp; đủ cấp thì phát sự kiện hạch toán, bộ hạch toán ghi sổ xong mới {@code POSTED}. Tháng đã chốt giá thành thì không duyệt được: chi
     * phí nhân công của tháng không đổi được nữa. Thứ tự khóa: ngày chốt, rồi tháng lương, rồi bảng lương.
     *
     * @throws BusinessException {@code PAYROLL_STALE}, {@code PAYROLL_PAID}, {@code COSTING_CLOSED}, lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('hr.payroll:approve')")
    @Transactional
    public Payroll approve(UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        Payroll payroll = find(id);
        requireScope(APPROVE, payroll.getOrgUnitId());
        ETags.requireVersion(payroll, expectedVersion);
        List<UUID> advanceLines = List.of();
        if (payroll.getStatus() == DocumentStatus.PENDING_APPROVAL) {
            dates.requireOpen(payroll.getDocDate());
            months.lockForApproval(payroll.getMonth());
            UUID original = payroll.getReversalOfId();
            if (original == null) {
                advanceLines = requireFresh(payroll).members().stream()
                        .flatMap(member -> member.advanceLineIds().stream())
                        .toList();
            } else {
                payments.requireUnpaid(original, payroll.getOrgUnitId(), payroll.getMonth());
            }
        }
        if (lifecycle.approve(payroll, comment, exceptionReason) == DocumentStatus.APPROVED) {
            Payroll approved = payrolls.saveAndFlush(payroll);
            UUID original = approved.getReversalOfId();
            if (original == null) {
                payments.deduct(id, advanceLines);
            } else {
                payments.releaseAdvances(original);
            }
            if (!posting.publish(approved)) {
                lifecycle.markPosted(approved);
            }
        }
        return saved(payroll);
    }

    /**
     * Lập phiếu đảo nháp của bảng lương đã ghi sổ, cùng tháng, cùng ngày hạch toán; đi cùng luồng duyệt. Ghi sổ phiếu đảo xong thì tháng mở lại cho
     * bảng công, phiếu báo công đoạn và bảng lương mới.
     *
     * @throws BusinessException {@code PAYROLL_NOT_REVERSIBLE}, {@code PAYROLL_PAID}, {@code COSTING_CLOSED}
     */
    @PreAuthorize("hasAuthority('hr.payroll:create')")
    @Transactional
    public Payroll reverse(UUID id, @Nullable String note) {
        Payroll original = locked(id);
        requireScope(CREATE, original.getOrgUnitId());
        if (original.getStatus() != DocumentStatus.POSTED || original.isReversal()) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_NOT_REVERSIBLE, "Chỉ đảo được bảng lương đã ghi sổ và không phải phiếu đảo.");
        }
        payrolls.findReversalId(id).ifPresent(existing -> {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_NOT_REVERSIBLE,
                    "Bảng lương " + original.getDocNo() + " đã có phiếu đảo " + existing + ".");
        });
        payments.requireUnpaid(id, original.getOrgUnitId(), original.getMonth());
        dates.requireOpen(original.getDocDate());
        Payroll reversal =
                saved(Payroll.reversalOf(original, note == null ? "Đảo bảng lương " + original.getDocNo() : note));
        posting.copyToReversal(original, reversal);
        entityManager.refresh(reversal);
        return reversal;
    }

    @PreAuthorize("hasAuthority('hr.payroll:approve')")
    @Transactional
    public Payroll returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Payroll payroll = find(id);
        requireScope(APPROVE, payroll.getOrgUnitId());
        ETags.requireVersion(payroll, expectedVersion);
        lifecycle.returnToDraft(payroll, comment);
        return saved(payroll);
    }

    @PreAuthorize("hasAuthority('hr.payroll:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /**
     * Ghi số của tệp nhập vào bảng lương nháp của pháp nhân và tháng, thêm hoặc đè dòng cùng người, cùng khoản; chưa có bảng lương thì lập mới. Người
     * gọi đã kiểm quyền.
     */
    void importInputs(UUID orgUnitId, YearMonth month, List<PayrollInput.Content> inputs) {
        List<UUID> existing = payrolls.effectiveIds(orgUnitId, month.atDay(1));
        Payroll payroll =
                existing.isEmpty() ? create(orgUnitId, month, null, null) : draftForLines(existing.getFirst());
        Map<PayrollInput.Key, PayrollInput.Content> merged = new LinkedHashMap<>();
        payroll.inputs().forEach(input -> merged.put(input.key(), input));
        inputs.forEach(input -> merged.put(input.key(), input));
        List<PayrollInput.Content> all = List.copyOf(merged.values());
        requireNone("inputs", problems(month, all));
        payroll.replaceInputs(all);
        saved(payroll);
    }

    /** Lỗi của các dòng nhập cho một pháp nhân và tháng; lỗi của cả bảng lương ghi ở dòng đầu. */
    List<InputProblem> importProblems(UUID orgUnitId, YearMonth month, List<PayrollInput.Content> inputs) {
        List<InputProblem> problems = new ArrayList<>(problems(month, inputs));
        for (UUID id : payrolls.effectiveIds(orgUnitId, month.atDay(1))) {
            if (find(id).getStatus() != DocumentStatus.DRAFT) {
                problems.add(new InputProblem(0, "orgUnitId", "Bảng lương của tháng không còn nháp."));
            }
        }
        return problems;
    }

    private List<InputProblem> problems(YearMonth month, List<PayrollInput.Content> inputs) {
        Set<String> codes = components.effective(month.atEndOfMonth()).stream()
                .filter(rule -> rule.appliesTo() == PayAppliesTo.INPUT)
                .map(PayRule::code)
                .collect(Collectors.toSet());
        Set<UUID> known =
                known(inputs.stream().map(PayrollInput.Content::employeeId).toList());
        Set<PayrollInput.Key> seen = new HashSet<>();
        List<InputProblem> problems = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            PayrollInput.Content input = inputs.get(i);
            boolean adjustment = SystemPayComponent.ADJUSTMENT.name().equals(input.componentCode());
            BigDecimal amount = input.amount();
            if (!known.contains(input.employeeId())) {
                problems.add(new InputProblem(i, "employeeId", "Không có nhân viên này."));
            }
            if (!adjustment && !codes.contains(input.componentCode())) {
                problems.add(new InputProblem(
                        i,
                        "componentCode",
                        "Không phải khoản nhập hằng tháng đang hiệu lực: " + input.componentCode()));
            }
            if (amount.stripTrailingZeros().scale() > 0 || amount.abs().compareTo(MAX_AMOUNT) >= 0) {
                problems.add(new InputProblem(i, "amount", "Số tiền là số nguyên đồng, dưới 16 chữ số."));
            } else if (amount.signum() == 0 || (amount.signum() < 0 && !adjustment)) {
                problems.add(new InputProblem(i, "amount", "Số tiền lớn hơn 0; chỉ ADJUSTMENT nhận số âm."));
            }
            if (!seen.add(input.key())) {
                problems.add(new InputProblem(i, "componentCode", "Một người một khoản chỉ một dòng."));
            }
        }
        return problems;
    }

    private Set<UUID> known(Collection<UUID> employeeIds) {
        return staff.of(employeeIds).keySet();
    }

    private static void requireNone(String list, List<InputProblem> problems) {
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_INVALID,
                    "Số nhập của tháng không hợp lệ.",
                    problems.stream()
                            .limit(MAX_VIOLATIONS)
                            .map(problem -> new FieldViolation(
                                    list + "[" + problem.index() + "]." + problem.field(), problem.message()))
                            .toList());
        }
    }

    /** So số liệu nguồn hiện tại với lúc tính. */
    private PayrollSources.Source requireFresh(Payroll payroll) {
        PayrollSources.Source source = sources.read(payroll);
        if (!source.hash().equals(payroll.getResult().getSourceHash())) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_STALE,
                    "Hợp đồng, bảng công, tiền khoán, tạm ứng, tham số hoặc số nhập đã đổi sau lần tính: tính lại rồi trình.");
        }
        // Kết quả tính bằng bản phát hành chưa có dòng chi phí: duyệt thì bảng lương sẽ "Đã ghi sổ" mà không có bút
        // toán.
        if (payroll.getResult().getGross().signum() != 0 && !posting.hasCosts(payroll)) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_STALE, "Lần tính này chưa có phần chi phí để hạch toán: tính lại rồi trình.");
        }
        return source;
    }

    private static void requirePayDate(YearMonth month, LocalDate payDate) {
        if (payDate.isBefore(month.atDay(1))
                || payDate.isAfter(month.plusYears(1).atEndOfMonth())) {
            throw invalid("payDate", "Ngày trả từ đầu tháng lương tới một năm sau.");
        }
    }

    private void requireScope(String permission, UUID orgUnitId) {
        masterData.requireWriteScope(permission, orgUnitId, "bảng lương của pháp nhân này");
    }

    private Payroll draft(UUID id, long expectedVersion, String permission) {
        Payroll payroll = locked(id);
        requireScope(permission, payroll.getOrgUnitId());
        ETags.requireVersion(payroll, expectedVersion);
        requireDraft(payroll);
        return payroll;
    }

    /** Nạp bằng khóa đã tăng phiên bản một lần. */
    private Payroll draftForLines(UUID id) {
        Payroll payroll = payrolls.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(UPDATE, payroll.getOrgUnitId());
        requireDraft(payroll);
        return editable(payroll);
    }

    /** Phiếu đảo mang đúng số của bản gốc nên không sửa, không tính lại; chỉ trình hoặc xóa. */
    private static Payroll editable(Payroll payroll) {
        if (payroll.isReversal()) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Phiếu đảo bảng lương không sửa hay tính lại được.");
        }
        return payroll;
    }

    private static void requireDraft(Payroll payroll) {
        if (payroll.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, tính, xóa được bảng lương còn nháp.");
        }
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(HrErrorCode.PAYROLL_INVALID, message, List.of(new FieldViolation(field, message)));
    }

    private Payroll locked(UUID id) {
        return payrolls.findForUpdate(id).orElseThrow(() -> notFound(id));
    }

    private Payroll find(UUID id) {
        return payrolls.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bảng lương " + id);
    }

    private Payroll saved(Payroll payroll) {
        Payroll saved = payrolls.saveAndFlush(payroll);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }
}
