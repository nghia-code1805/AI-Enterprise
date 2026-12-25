package vn.mep.hr.internal.leave;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.PostedTimesheets;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.hr.internal.calendar.WorkCalendars;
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

/**
 * Đơn nghỉ và phép năm (thiết kế GĐ 4 mục 4): lập, sửa, trình, hủy ({@code hr.leave:create}), duyệt và trả về ({@code :approve}), xem
 * ({@code :read}). Mọi thao tác ghi kiểm phạm vi theo đơn vị của nhân viên. Trình và duyệt khóa dòng nhân viên rồi xét trùng đơn khác, trùng
 * bảng công đã duyệt và số phép còn lại, nên hai đơn duyệt cùng lúc không tiêu chung một ngày phép.
 */
@Service
public class LeaveService {

    static final String TOPIC = "hr.leave_request";
    static final String ENTITLEMENT_TOPIC = "hr.leave_entitlement";

    private static final String CREATE = "hr.leave:create";
    private static final String APPROVE = "hr.leave:approve";
    private static final BigDecimal MAX_DAYS = BigDecimal.valueOf(366);

    private final LeaveRequestRepository requests;
    private final LeaveEntitlementRepository entitlements;
    private final StaffDirectory staff;
    private final PostedTimesheets posted;
    private final WorkCalendars calendars;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;

    LeaveService(
            LeaveRequestRepository requests,
            LeaveEntitlementRepository entitlements,
            StaffDirectory staff,
            PostedTimesheets posted,
            WorkCalendars calendars,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.requests = requests;
        this.entitlements = entitlements;
        this.staff = staff;
        this.posted = posted;
        this.calendars = calendars;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
    }

    /** Phép năm kèm số đã nghỉ (gồm phần trước khi dùng MEP) và số còn lại. */
    public record Balance(LeaveEntitlement entitlement, BigDecimal usedDays, BigDecimal remainingDays) {}

    @PreAuthorize("hasAuthority('hr.leave:read')")
    @Transactional(readOnly = true)
    public Page<LeaveRequest> page(
            @Nullable UUID employeeId,
            @Nullable DocumentStatus status,
            LocalDate from,
            LocalDate to,
            Pageable pageable) {
        return requests.search(employeeId, status, from, to, pageable);
    }

    @PreAuthorize("hasAuthority('hr.leave:read')")
    @Transactional(readOnly = true)
    public LeaveRequest get(UUID id) {
        return find(id);
    }

    /** @throws BusinessException {@code LEAVE_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('hr.leave:create')")
    @Transactional
    public LeaveRequest create(@Nullable LocalDate docDate, LeaveRequest.Content content) {
        Staff employee = checked(content);
        return saved(new LeaveRequest(employee.orgUnitId(), docDate == null ? today() : docDate, content));
    }

    /** @throws BusinessException như {@link #create}; {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('hr.leave:create')")
    @Transactional
    public LeaveRequest update(
            UUID id, long expectedVersion, @Nullable LocalDate docDate, LeaveRequest.Content content) {
        LeaveRequest request = find(id);
        requireScope(CREATE, request.getOrgUnitId());
        ETags.requireVersion(request, expectedVersion);
        requireDraft(request);
        if (request.isCancellation()) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Đơn hủy không sửa được; xóa rồi lập lại.");
        }
        Staff employee = checked(content);
        request.change(employee.orgUnitId(), docDate == null ? request.getDocDate() : docDate, content);
        return saved(request);
    }

    @PreAuthorize("hasAuthority('hr.leave:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        LeaveRequest request = find(id);
        requireScope(CREATE, request.getOrgUnitId());
        ETags.requireVersion(request, expectedVersion);
        requireDraft(request);
        requests.delete(request);
        requests.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code LEAVE_INVALID}, {@code LEAVE_BALANCE_EXCEEDED}, lỗi của khung chứng từ */
    @PreAuthorize("hasAuthority('hr.leave:create')")
    @Transactional
    public LeaveRequest submit(UUID id, @Nullable String comment) {
        LeaveRequest request = find(id);
        requireScope(CREATE, request.getOrgUnitId());
        requireFits(request);
        lifecycle.submit(request, comment);
        return saved(request);
    }

    @PreAuthorize("hasAuthority('hr.leave:approve')")
    @Transactional
    public LeaveRequest approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        LeaveRequest request = find(id);
        requireScope(APPROVE, request.getOrgUnitId());
        ETags.requireVersion(request, expectedVersion);
        requireFits(request);
        lifecycle.approve(request, comment, exceptionReason);
        return saved(request);
    }

    @PreAuthorize("hasAuthority('hr.leave:approve')")
    @Transactional
    public LeaveRequest returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        LeaveRequest request = find(id);
        requireScope(APPROVE, request.getOrgUnitId());
        ETags.requireVersion(request, expectedVersion);
        lifecycle.returnToDraft(request, comment);
        return saved(request);
    }

    /**
     * Lập đơn hủy nháp cho đơn đã duyệt; đơn gốc còn hiệu lực tới khi đơn hủy được duyệt.
     *
     * @throws BusinessException {@code DOCUMENT_INVALID_STATE}, {@code LEAVE_INVALID}
     */
    @PreAuthorize("hasAuthority('hr.leave:create')")
    @Transactional
    public LeaveRequest cancel(UUID id, String reason) {
        LeaveRequest original = find(id);
        requireScope(CREATE, original.getOrgUnitId());
        staff.lock(original.content().employeeId());
        if (original.getStatus() != DocumentStatus.APPROVED || original.isCancellation()) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ hủy được đơn nghỉ đã duyệt; đơn nháp thì xóa.");
        }
        requests.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Đơn " + original.getDocNo() + " đã có đơn hủy " + existing.requireId() + ".");
        });
        requireNotOnTimesheet(original.content());
        return saved(LeaveRequest.cancellationOf(original, today(), reason));
    }

    @PreAuthorize("hasAuthority('hr.leave:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    @PreAuthorize("hasAuthority('hr.leave:read')")
    @Transactional(readOnly = true)
    public Page<Balance> balances(int year, @Nullable UUID employeeId, Pageable pageable) {
        return entitlements.search(year, employeeId, pageable).map(this::balance);
    }

    /** @throws BusinessException {@code LEAVE_INVALID} khi nhân viên đã có phép năm của năm đó */
    @PreAuthorize("hasAuthority('hr.leave:create')")
    @Transactional
    public Balance addEntitlement(
            UUID employeeId, int year, BigDecimal entitled, BigDecimal openingUsed, @Nullable String note) {
        Staff employee = staff.lock(employeeId).orElseThrow(() -> notFound("nhân viên", employeeId));
        requireScope(CREATE, employee.orgUnitId());
        if (entitlements.findByEmployeeIdAndLeaveYear(employeeId, year).isPresent()) {
            throw invalid(List.of(new FieldViolation("year", "Đã khai phép năm của năm này; sửa dòng đang có.")));
        }
        return changed(new LeaveEntitlement(employeeId, year), entitled, openingUsed, note);
    }

    /** @throws BusinessException {@code LEAVE_BALANCE_EXCEEDED} khi số mới ít hơn số đã nghỉ */
    @PreAuthorize("hasAuthority('hr.leave:create')")
    @Transactional
    public Balance changeEntitlement(
            UUID id, long expectedVersion, BigDecimal entitled, BigDecimal openingUsed, @Nullable String note) {
        LeaveEntitlement entitlement = entitlements.findById(id).orElseThrow(() -> notFound("phép năm", id));
        Staff employee = staff.lock(entitlement.getEmployeeId()).orElseThrow();
        requireScope(CREATE, employee.orgUnitId());
        ETags.requireVersion(entitlement, expectedVersion);
        return changed(entitlement, entitled, openingUsed, note);
    }

    /** Lỗi của số phép định khai cho một nhân viên; dùng khi kiểm tệp nhập. */
    List<FieldViolation> entitlementProblems(UUID employeeId, int year, BigDecimal entitled, BigDecimal openingUsed) {
        List<FieldViolation> violations = dayViolations(entitled, openingUsed);
        if (violations.isEmpty()) {
            BigDecimal used = openingUsed.add(requestedDays(employeeId, year));
            if (used.compareTo(entitled) > 0) {
                violations.add(new FieldViolation(
                        "entitledDays",
                        "Nhân viên đã nghỉ " + plain(used) + " ngày phép của năm, nhiều hơn số được hưởng."));
            }
        }
        return violations;
    }

    /** Khai phép năm từ tệp nhập, năm đã khai thì thay số cũ; quyền do {@link LeaveEntitlementImportTarget} kiểm. */
    void putEntitlement(UUID employeeId, int year, BigDecimal entitled, BigDecimal openingUsed, @Nullable String note) {
        Staff employee = staff.lock(employeeId).orElseThrow(() -> notFound("nhân viên", employeeId));
        requireScope(CREATE, employee.orgUnitId());
        LeaveEntitlement entitlement = entitlements
                .findByEmployeeIdAndLeaveYear(employeeId, year)
                .orElseGet(() -> new LeaveEntitlement(employeeId, year));
        changed(entitlement, entitled, openingUsed, note);
    }

    private Balance changed(
            LeaveEntitlement entitlement, BigDecimal entitled, BigDecimal openingUsed, @Nullable String note) {
        List<FieldViolation> violations = dayViolations(entitled, openingUsed);
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        entitlement.change(entitled, openingUsed, note);
        LeaveEntitlement saved = entitlements.saveAndFlush(entitlement);
        Balance balance = balance(saved);
        if (balance.remainingDays().signum() < 0) {
            throw new BusinessException(
                    HrErrorCode.LEAVE_BALANCE_EXCEEDED,
                    "Nhân viên đã nghỉ " + plain(balance.usedDays()) + " ngày phép của năm, nhiều hơn số được hưởng.");
        }
        platform.notifyChange(ENTITLEMENT_TOPIC, saved.requireId());
        return balance;
    }

    private static List<FieldViolation> dayViolations(BigDecimal entitled, BigDecimal openingUsed) {
        List<FieldViolation> violations = new ArrayList<>();
        requireDays("entitledDays", entitled, violations);
        requireDays("openingUsedDays", openingUsed, violations);
        if (violations.isEmpty() && openingUsed.compareTo(entitled) > 0) {
            violations.add(new FieldViolation("openingUsedDays", "Không quá số ngày được hưởng."));
        }
        return violations;
    }

    /** Số ngày phép của các đơn đã duyệt trong năm. */
    private BigDecimal requestedDays(UUID employeeId, int leaveYear) {
        Year year = Year.of(leaveYear);
        return requests.annualDays(employeeId, year.atDay(1), year.atMonth(12).atEndOfMonth());
    }

    private Balance balance(LeaveEntitlement entitlement) {
        BigDecimal used = entitlement
                .getOpeningUsedDays()
                .add(requestedDays(entitlement.getEmployeeId(), entitlement.getLeaveYear()));
        return new Balance(entitlement, used, entitlement.getEntitledDays().subtract(used));
    }

    private static void requireDays(String field, BigDecimal value, List<FieldViolation> violations) {
        if (value.signum() < 0
                || value.compareTo(MAX_DAYS) > 0
                || value.stripTrailingZeros().scale() > 4) {
            violations.add(new FieldViolation(field, "Từ 0 đến 366, tối đa bốn chữ số lẻ."));
        }
    }

    /** Kiểm nội dung đơn (chưa xét đơn khác, bảng công, số phép: xét lúc trình và duyệt) và phạm vi của người lập. */
    private Staff checked(LeaveRequest.Content content) {
        Staff employee = staff.of(List.of(content.employeeId())).get(content.employeeId());
        List<FieldViolation> violations = violations(content, employee);
        if (!violations.isEmpty() || employee == null) {
            throw invalid(violations);
        }
        requireScope(CREATE, employee.orgUnitId());
        return employee;
    }

    private List<FieldViolation> violations(LeaveRequest.Content content, @Nullable Staff employee) {
        if (employee == null) {
            return List.of(new FieldViolation("employeeId", "Không có nhân viên này."));
        }
        List<FieldViolation> violations = new ArrayList<>(LeaveRules.ofDates(content));
        if (violations.isEmpty()) {
            violations.addAll(LeaveRules.ofDays(content, calendars.between(content.fromDate(), content.toDate())));
            if (!employee.employedOn(content.fromDate()) || !employee.employedOn(content.toDate())) {
                violations.add(new FieldViolation("fromDate", "Nhân viên không làm việc trong cả khoảng này."));
            }
        }
        return violations;
    }

    /** Khóa nhân viên rồi xét đơn với đơn khác, bảng công đã duyệt và số phép còn lại. */
    private void requireFits(LeaveRequest request) {
        LeaveRequest.Content content = request.content();
        Staff employee = staff.lock(content.employeeId()).orElseThrow();
        requireNotOnTimesheet(content);
        if (request.isCancellation()) {
            return;
        }
        List<FieldViolation> violations = violations(content, employee);
        for (LeaveRequest other :
                requests.effective(List.of(content.employeeId()), content.fromDate(), content.toDate())) {
            violations.add(new FieldViolation("fromDate", "Trùng ngày với đơn " + other.getDocNo() + " đã duyệt."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        if (content.leaveType() == LeaveType.ANNUAL) {
            requireBalance(content);
        }
    }

    private void requireBalance(LeaveRequest.Content content) {
        int year = content.fromDate().getYear();
        LeaveEntitlement entitlement = entitlements
                .findByEmployeeIdAndLeaveYear(content.employeeId(), year)
                .orElseThrow(() -> new BusinessException(
                        HrErrorCode.LEAVE_BALANCE_EXCEEDED, "Chưa khai phép năm " + year + " của nhân viên."));
        BigDecimal remaining = balance(entitlement).remainingDays();
        if (content.days().compareTo(remaining) > 0) {
            throw new BusinessException(
                    HrErrorCode.LEAVE_BALANCE_EXCEEDED,
                    "Phép năm " + year + " còn " + plain(remaining) + " ngày, đơn xin " + plain(content.days())
                            + " ngày.");
        }
    }

    /** Bảng công đã duyệt là số trả lương của tháng: phải đảo bảng công trước khi đổi ngày nghỉ của những ngày đó. */
    private void requireNotOnTimesheet(LeaveRequest.Content content) {
        posted.days(List.of(content.employeeId()), content.fromDate(), content.toDate()).stream()
                .findFirst()
                .ifPresent(day -> {
                    throw invalid(List.of(new FieldViolation(
                            "fromDate",
                            "Ngày " + day.workDate() + " đã có trên bảng công " + day.docNo()
                                    + " đã duyệt; đảo bảng công trước.")));
                });
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(HrErrorCode.LEAVE_INVALID, "Đơn nghỉ hoặc phép năm không hợp lệ.", violations);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private void requireScope(String permission, UUID orgUnitId) {
        masterData.requireWriteScope(permission, orgUnitId, "nghỉ phép của đơn vị này");
    }

    private static void requireDraft(LeaveRequest request) {
        if (request.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được đơn nghỉ còn nháp.");
        }
    }

    private LeaveRequest saved(LeaveRequest request) {
        LeaveRequest saved = requests.saveAndFlush(request);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private LeaveRequest find(UUID id) {
        return requests.findById(id).orElseThrow(() -> notFound("đơn nghỉ", id));
    }

    private static BusinessException notFound(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }
}
