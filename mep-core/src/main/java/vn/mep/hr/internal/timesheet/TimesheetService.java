package vn.mep.hr.internal.timesheet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.hr.internal.PayrollMonths;
import vn.mep.hr.internal.PostedTimesheets;
import vn.mep.hr.internal.PostedTimesheets.PostedDay;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.hr.internal.calendar.WorkCalendars.ShiftHours;
import vn.mep.hr.internal.leave.LeaveRequest;
import vn.mep.hr.internal.leave.LeaveRequests;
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
import vn.mep.platform.kernel.StepUp;

/**
 * Bảng công (thiết kế GĐ 4 mục 4): lập, sửa, điền sẵn, trình, đảo ({@code hr.timesheet:create}), duyệt và trả về ({@code :approve}), xem
 * ({@code :read}). Mọi thao tác ghi kiểm phạm vi theo đơn vị của bảng công.
 * <ul>
 *   <li><b>Lưu:</b> kiểm dạng của dòng ({@link TimesheetRules#ofLines}); mỗi đơn vị mỗi tháng một bảng công còn hiệu lực.</li>
 *   <li><b>Trình và mỗi lần duyệt:</b> khóa các nhân viên theo id rồi kiểm lại, thêm đơn nghỉ và bảng công khác
 *       ({@link TimesheetRules#ofFit}), nên hai bảng công duyệt cùng lúc không giữ chung một ngày của một người.</li>
 *   <li><b>Đảo:</b> phiếu đảo mang đúng dòng gốc; ghi sổ xong thì các ngày đó lập lại được. Duyệt phiếu đảo cần đăng nhập hai lớp.</li>
 * </ul>
 */
@Service
public class TimesheetService {

    static final String TOPIC = "hr.timesheet";

    private static final String CREATE = "hr.timesheet:create";
    private static final String APPROVE = "hr.timesheet:approve";

    /** Một phản hồi lỗi nêu tối đa chừng này dòng sai; bảng công hàng nghìn dòng sai cùng kiểu thì sửa đợt đầu là thấy. */
    private static final int MAX_VIOLATIONS = 200;

    private final TimesheetRepository timesheets;
    private final StaffDirectory staff;
    private final PostedTimesheets posted;
    private final WorkCalendars calendars;
    private final LeaveRequests leaves;
    private final HrLocks locks;
    private final PayrollMonths payrollMonths;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final StepUp stepUp;
    private final Clock clock;

    TimesheetService(
            TimesheetRepository timesheets,
            StaffDirectory staff,
            PostedTimesheets posted,
            WorkCalendars calendars,
            LeaveRequests leaves,
            HrLocks locks,
            PayrollMonths payrollMonths,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            StepUp stepUp,
            Clock clock) {
        this.timesheets = timesheets;
        this.staff = staff;
        this.posted = posted;
        this.calendars = calendars;
        this.leaves = leaves;
        this.locks = locks;
        this.payrollMonths = payrollMonths;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.stepUp = stepUp;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('hr.timesheet:read')")
    @Transactional(readOnly = true)
    public Page<Timesheet> page(
            YearMonth from,
            YearMonth to,
            @Nullable UUID orgUnitId,
            @Nullable DocumentStatus status,
            Pageable pageable) {
        return timesheets.search(from.atDay(1), to.atDay(1), orgUnitId, status, pageable);
    }

    @PreAuthorize("hasAuthority('hr.timesheet:read')")
    @Transactional(readOnly = true)
    public Timesheet get(UUID id) {
        return loaded(find(id));
    }

    /** @throws BusinessException {@code TIMESHEET_INVALID}, {@code TIMESHEET_DUPLICATE}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    @Transactional
    public Timesheet create(Timesheet.Header header, List<TimesheetLine.Content> lines) {
        requireScope(CREATE, header.orgUnitId());
        requireValid(header);
        requireOnlyTimesheet(header, null);
        return written(new Timesheet(header), lines);
    }

    /**
     * Sửa bảng công nháp, thay cả bộ dòng. Phiếu đảo không sửa được.
     *
     * @throws BusinessException như {@link #create}; {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    @Transactional
    public Timesheet update(UUID id, long expectedVersion, Timesheet.Header header, List<TimesheetLine.Content> lines) {
        Timesheet timesheet = editable(id, expectedVersion);
        requireScope(CREATE, header.orgUnitId());
        requireValid(header);
        requireOnlyTimesheet(header, id);
        timesheet.change(header);
        return written(timesheet, lines);
    }

    /**
     * Điền sẵn cả tháng, thay mọi dòng đang có: mỗi nhân viên của đơn vị mỗi ngày làm việc một dòng theo ca mặc định, ngày lễ và đơn nghỉ đã
     * duyệt.
     *
     * @param includeSubUnits lấy cả nhân viên của các đơn vị bên dưới
     */
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    @Transactional
    public Timesheet prefill(UUID id, long expectedVersion, boolean includeSubUnits) {
        Timesheet timesheet = editable(id, expectedVersion);
        UUID unit = timesheet.getOrgUnitId();
        YearMonth month = timesheet.getMonth();
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        List<Staff> people = staff.inUnits(includeSubUnits ? within(unit) : Set.of(unit), from, to);
        Set<UUID> ids = people.stream().map(Staff::id).collect(Collectors.toSet());
        Map<TimesheetLine.Key, TimesheetRules.LeaveDay> leaveDays = leaveDays(ids, month);
        Set<TimesheetLine.Key> elsewhere = elsewhere(ids, month).keySet();
        WorkCalendar calendar = calendars.between(from, to);
        ShiftHours shift = calendars.defaultShift().orElse(null);
        return written(
                timesheet,
                people.stream()
                        .flatMap(employee ->
                                TimesheetRules.prefill(employee, month, calendar, shift, leaveDays, elsewhere).stream())
                        .toList());
    }

    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Timesheet timesheet = find(id);
        requireScope(CREATE, timesheet.getOrgUnitId());
        ETags.requireVersion(timesheet, expectedVersion);
        requireDraft(timesheet);
        timesheets.delete(timesheet);
        timesheets.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code TIMESHEET_INVALID}, lỗi của khung chứng từ */
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    @Transactional
    public Timesheet submit(UUID id, @Nullable String comment) {
        Timesheet timesheet = find(id);
        requireScope(CREATE, timesheet.getOrgUnitId());
        requireFits(timesheet);
        lifecycle.submit(timesheet, comment);
        return saved(timesheet);
    }

    /**
     * Duyệt một cấp; đủ cấp thì ghi sổ ngay, không bút toán.
     *
     * @throws BusinessException {@code PAYROLL_CLOSED} khi có người mà bảng lương của tháng đã duyệt
     */
    @PreAuthorize("hasAuthority('hr.timesheet:approve')")
    @Transactional
    public Timesheet approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        Timesheet timesheet = find(id);
        requireScope(APPROVE, timesheet.getOrgUnitId());
        ETags.requireVersion(timesheet, expectedVersion);
        if (timesheet.isReversal()) {
            stepUp.require();
        }
        requireFits(timesheet);
        payrollMonths.requireOpen(timesheet.getMonth(), employees(contents(timesheet)));
        if (lifecycle.approve(timesheet, comment, exceptionReason) == DocumentStatus.APPROVED) {
            Timesheet approved = timesheets.saveAndFlush(timesheet);
            lifecycle.markPosted(approved);
            return saved(approved);
        }
        return saved(timesheet);
    }

    @PreAuthorize("hasAuthority('hr.timesheet:approve')")
    @Transactional
    public Timesheet returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Timesheet timesheet = find(id);
        requireScope(APPROVE, timesheet.getOrgUnitId());
        ETags.requireVersion(timesheet, expectedVersion);
        lifecycle.returnToDraft(timesheet, comment);
        return saved(timesheet);
    }

    /** @throws BusinessException {@code TIMESHEET_NOT_REVERSIBLE}, {@code PAYROLL_CLOSED} */
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    @Transactional
    public Timesheet reverse(UUID id, @Nullable String note) {
        Timesheet original = timesheets.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        if (original.getStatus() != DocumentStatus.POSTED || original.isReversal()) {
            throw new BusinessException(
                    HrErrorCode.TIMESHEET_NOT_REVERSIBLE, "Chỉ đảo được bảng công đã duyệt và không phải phiếu đảo.");
        }
        timesheets.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    HrErrorCode.TIMESHEET_NOT_REVERSIBLE,
                    "Bảng công " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        payrollMonths.requireOpen(original.getMonth(), employees(contents(original)));
        LocalDate today = LocalDate.now(clock);
        LocalDate docDate = today.isBefore(original.getDocDate()) ? original.getDocDate() : today;
        return saved(
                Timesheet.reversalOf(original, docDate, note == null ? "Đảo bảng công " + original.getDocNo() : note));
    }

    @PreAuthorize("hasAuthority('hr.timesheet:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Điều cần kiểm trước khi duyệt: ngày làm việc thiếu dòng, vượt giờ làm thêm của tháng và của năm. Phiếu đảo thì không có. */
    @PreAuthorize("hasAuthority('hr.timesheet:read')")
    @Transactional(readOnly = true)
    public List<TimesheetCheck> checks(UUID id) {
        Timesheet timesheet = find(id);
        if (timesheet.isReversal()) {
            return List.of();
        }
        YearMonth month = timesheet.getMonth();
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        Map<UUID, List<TimesheetLine.Content>> byEmployee =
                contents(timesheet).stream().collect(Collectors.groupingBy(TimesheetLine.Content::employeeId));
        List<Staff> people = staff.inUnits(Set.of(timesheet.getOrgUnitId()), from, to);
        List<UUID> ids = new ArrayList<>(people.stream().map(Staff::id).toList());
        byEmployee.keySet().stream()
                .filter(employee -> !ids.contains(employee))
                .sorted()
                .forEach(ids::add);
        List<TimesheetCheck> checks = new ArrayList<>(missingDays(people, byEmployee, month));

        boolean extended = calendars.setting().extendedOvertime();
        BigDecimal monthLimit =
                platform.legalParam("overtime.limit.month", null, to).value();
        BigDecimal yearLimit = platform.legalParam(
                        extended ? "overtime.limit.year_extended" : "overtime.limit.year", null, to)
                .value();
        // Phần của các bảng công khác trong năm; của chính bảng này thì lấy từ dòng đang có.
        Map<UUID, BigDecimal> monthElsewhere = new HashMap<>();
        Map<UUID, BigDecimal> yearElsewhere = new HashMap<>(posted.openingOvertime(ids, month.getYear()));
        for (PostedDay day : posted.days(ids, from.withDayOfYear(1), to)) {
            if (day.docNo().equals(timesheet.getDocNo())) {
                continue;
            }
            yearElsewhere.merge(day.employeeId(), day.overtimeHours(), BigDecimal::add);
            if (!day.workDate().isBefore(from)) {
                monthElsewhere.merge(day.employeeId(), day.overtimeHours(), BigDecimal::add);
            }
        }
        for (UUID employee : ids) {
            BigDecimal own = byEmployee.getOrDefault(employee, List.of()).stream()
                    .map(line -> line.overtimeDayHours().add(line.overtimeNightHours()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            over(TimesheetCheck.Kind.OVERTIME_MONTH, employee, own, monthElsewhere, monthLimit, checks);
            over(TimesheetCheck.Kind.OVERTIME_YEAR, employee, own, yearElsewhere, yearLimit, checks);
        }
        return checks;
    }

    private static void over(
            TimesheetCheck.Kind kind,
            UUID employee,
            BigDecimal own,
            Map<UUID, BigDecimal> elsewhere,
            BigDecimal limit,
            List<TimesheetCheck> checks) {
        BigDecimal total = own.add(elsewhere.getOrDefault(employee, BigDecimal.ZERO));
        if (own.signum() > 0 && total.compareTo(limit) > 0) {
            checks.add(new TimesheetCheck(kind, employee, total, limit));
        }
    }

    private List<TimesheetCheck> missingDays(
            List<Staff> people, Map<UUID, List<TimesheetLine.Content>> byEmployee, YearMonth month) {
        WorkCalendar calendar = calendars.between(month.atDay(1), month.atEndOfMonth());
        Set<TimesheetLine.Key> covered =
                elsewhere(people.stream().map(Staff::id).toList(), month).keySet();
        List<TimesheetCheck> checks = new ArrayList<>();
        for (Staff employee : people) {
            Set<LocalDate> dates = byEmployee.getOrDefault(employee.id(), List.of()).stream()
                    .map(TimesheetLine.Content::workDate)
                    .collect(Collectors.toSet());
            long missing = month.atDay(1)
                    .datesUntil(month.atEndOfMonth().plusDays(1))
                    .filter(date -> !calendar.isRestDay(date)
                            && employee.employedOn(date)
                            && !dates.contains(date)
                            && !covered.contains(new TimesheetLine.Key(employee.id(), date)))
                    .count();
            if (missing > 0) {
                checks.add(new TimesheetCheck(
                        TimesheetCheck.Kind.MISSING_DAYS, employee.id(), BigDecimal.valueOf(missing), BigDecimal.ZERO));
            }
        }
        return checks;
    }

    /**
     * Ghi dòng của tệp nhập vào bảng công nháp của đơn vị và tháng, thêm hoặc đè dòng cùng người, cùng ngày; chưa có bảng công thì lập mới.
     */
    void importLines(UUID orgUnitId, YearMonth month, List<TimesheetLine.Content> lines) {
        TimesheetRepository.Effective existing =
                timesheets.findEffective(orgUnitId, month.atDay(1)).orElse(null);
        if (existing == null) {
            create(new Timesheet.Header(orgUnitId, month, importDate(month), null), lines);
            return;
        }
        Timesheet draft = editable(existing.getId());
        Map<TimesheetLine.Key, TimesheetLine.Content> merged = new HashMap<>();
        contents(draft).forEach(line -> merged.put(line.key(), line));
        lines.forEach(line -> merged.put(line.key(), line));
        written(draft, List.copyOf(merged.values()));
    }

    /** Lỗi của các dòng nhập cho một đơn vị và tháng; lỗi của cả bảng công ghi ở dòng đầu. */
    List<TimesheetRules.Problem> importProblems(UUID orgUnitId, YearMonth month, List<TimesheetLine.Content> lines) {
        List<TimesheetRules.Problem> problems =
                new ArrayList<>(TimesheetRules.ofLines(context(orgUnitId, month, lines), lines));
        timesheets
                .findEffective(orgUnitId, month.atDay(1))
                .filter(existing -> existing.getStatus() != DocumentStatus.DRAFT)
                .ifPresent(existing -> problems.add(new TimesheetRules.Problem(
                        0, "orgUnitId", "Đơn vị đã có bảng công của tháng này và không còn nháp.")));
        return problems;
    }

    private LocalDate importDate(YearMonth month) {
        LocalDate today = LocalDate.now(clock);
        return today.isBefore(month.atDay(1)) ? month.atDay(1) : today;
    }

    private Timesheet written(Timesheet timesheet, List<TimesheetLine.Content> lines) {
        TimesheetRules.Context context = context(timesheet.getOrgUnitId(), timesheet.getMonth(), lines);
        requireNone(TimesheetRules.ofLines(context, lines));
        timesheet.replaceLines(lines, context.calendar()::typeOf);
        return saved(timesheet);
    }

    private TimesheetRules.Context context(UUID orgUnitId, YearMonth month, List<TimesheetLine.Content> lines) {
        return new TimesheetRules.Context(
                month,
                calendars.between(month.atDay(1), month.atEndOfMonth()),
                within(orgUnitId),
                staff.of(employees(lines)),
                calendars.shifts());
    }

    /** Khóa mọi nhân viên của bảng công rồi xét lại từng dòng. Phiếu đảo mang đúng dòng gốc nên không xét. */
    private void requireFits(Timesheet timesheet) {
        List<TimesheetLine.Content> lines = contents(timesheet);
        Set<UUID> ids = employees(lines);
        staff.lock(ids);
        if (timesheet.isReversal()) {
            return;
        }
        if (lines.isEmpty()) {
            throw new BusinessException(
                    HrErrorCode.TIMESHEET_INVALID,
                    "Bảng công chưa có dòng nào.",
                    List.of(new FieldViolation("lines", "Nhập dòng hoặc điền sẵn trước khi trình.")));
        }
        YearMonth month = timesheet.getMonth();
        TimesheetRules.Context context = context(timesheet.getOrgUnitId(), month, lines);
        List<TimesheetRules.Problem> problems = new ArrayList<>(TimesheetRules.ofLines(context, lines));
        problems.addAll(TimesheetRules.ofFit(
                context.calendar(),
                lines,
                timesheet.sortedLines().stream().map(TimesheetLine::getDayType).toList(),
                leaveDays(ids, month),
                elsewhere(ids, month)));
        requireNone(problems);
    }

    /** Ngày nghỉ theo đơn; đọc lịch cho hết khoảng của các đơn vì đơn có thể bắt đầu từ tháng trước. */
    private Map<TimesheetLine.Key, TimesheetRules.LeaveDay> leaveDays(Collection<UUID> employeeIds, YearMonth month) {
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        List<LeaveRequest> requests = leaves.effective(employeeIds, from, to);
        for (LeaveRequest request : requests) {
            LocalDate first = request.content().fromDate();
            LocalDate last = request.content().toDate();
            from = first.isBefore(from) ? first : from;
            to = last.isAfter(to) ? last : to;
        }
        return TimesheetRules.leaveDays(requests, calendars.between(from, to));
    }

    /** Ngày của tháng đang nằm trên bảng công đã duyệt, kèm số bảng công. */
    private Map<TimesheetLine.Key, String> elsewhere(Collection<UUID> employeeIds, YearMonth month) {
        return posted.days(employeeIds, month.atDay(1), month.atEndOfMonth()).stream()
                .collect(Collectors.toMap(
                        day -> new TimesheetLine.Key(day.employeeId(), day.workDate()),
                        PostedDay::docNo,
                        (first, second) -> first));
    }

    private Set<UUID> within(UUID orgUnitId) {
        return masterData.orgUnitsWithin(List.of(orgUnitId)).getOrDefault(orgUnitId, Set.of());
    }

    private static Set<UUID> employees(List<TimesheetLine.Content> lines) {
        return lines.stream().map(TimesheetLine.Content::employeeId).collect(Collectors.toSet());
    }

    private static List<TimesheetLine.Content> contents(Timesheet timesheet) {
        return timesheet.sortedLines().stream().map(TimesheetLine::content).toList();
    }

    private void requireValid(Timesheet.Header header) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(header.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị không có hoặc đã ngừng dùng."));
        }
        if (header.docDate().isBefore(header.month().atDay(1))) {
            violations.add(new FieldViolation("docDate", "Ngày lập không trước tháng của bảng công."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(HrErrorCode.TIMESHEET_INVALID, "Bảng công không hợp lệ.", violations);
        }
    }

    private void requireOnlyTimesheet(Timesheet.Header header, @Nullable UUID self) {
        locks.lock(TOPIC);
        timesheets
                .findEffective(header.orgUnitId(), header.month().atDay(1))
                .filter(other -> !other.getId().equals(self))
                .ifPresent(other -> {
                    String no = other.getDocNo();
                    throw new BusinessException(
                            HrErrorCode.TIMESHEET_DUPLICATE,
                            "Đơn vị đã có bảng công của tháng này: " + (no == null ? other.getId() : no)
                                    + ". Sửa bảng công đó, hoặc đảo nó rồi lập lại.");
                });
    }

    private static void requireNone(List<TimesheetRules.Problem> problems) {
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    HrErrorCode.TIMESHEET_INVALID,
                    "Bảng công có " + problems.size() + " lỗi ở các dòng.",
                    problems.stream()
                            .limit(MAX_VIOLATIONS)
                            .map(problem -> new FieldViolation(
                                    "lines[" + problem.index() + "]." + problem.field(), problem.message()))
                            .toList());
        }
    }

    /** Bảng công nháp để sửa dòng: đã tăng phiên bản một lần lúc nạp. */
    private Timesheet editable(UUID id, long expectedVersion) {
        Timesheet timesheet = timesheets.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, timesheet.getOrgUnitId());
        ETags.requireVersion(timesheet, expectedVersion + 1);
        return requireEditable(timesheet);
    }

    /** Như trên, cho tệp nhập: người nhập không cầm phiên bản nào, dòng được gộp vào bản mới nhất dưới khóa. */
    private Timesheet editable(UUID id) {
        Timesheet timesheet = timesheets.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, timesheet.getOrgUnitId());
        return requireEditable(timesheet);
    }

    private static Timesheet requireEditable(Timesheet timesheet) {
        requireDraft(timesheet);
        if (timesheet.isReversal()) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        return timesheet;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        masterData.requireWriteScope(permission, orgUnitId, "bảng công của đơn vị này");
    }

    private static void requireDraft(Timesheet timesheet) {
        if (timesheet.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được bảng công còn nháp.");
        }
    }

    private Timesheet saved(Timesheet timesheet) {
        Timesheet saved = timesheets.saveAndFlush(timesheet);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private Timesheet find(UUID id) {
        return timesheets.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Nạp dòng khi còn trong transaction. */
    private static Timesheet loaded(Timesheet timesheet) {
        timesheet.sortedLines();
        return timesheet;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bảng công " + id);
    }
}
