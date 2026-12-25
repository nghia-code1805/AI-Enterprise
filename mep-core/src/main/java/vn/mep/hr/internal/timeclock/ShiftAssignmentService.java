package vn.mep.hr.internal.timeclock;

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
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.hr.internal.calendar.WorkCalendars.ShiftHours;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Phân ca (quyền {@code hr.shift-assignment:read|create|update}); thao tác ghi khóa dòng nhân viên và kiểm phạm vi theo đơn vị của người
 * đó. Một người một ngày tối đa một dòng.
 */
@Service
public class ShiftAssignmentService {

    static final String TOPIC = "hr.shift_assignment";

    private static final String CREATE = "hr.shift-assignment:create";
    private static final String UPDATE = "hr.shift-assignment:update";

    private final ShiftAssignmentRepository assignments;
    private final StaffDirectory staff;
    private final WorkCalendars calendars;
    private final MasterDataApi masterData;
    private final PlatformApi platform;

    ShiftAssignmentService(
            ShiftAssignmentRepository assignments,
            StaffDirectory staff,
            WorkCalendars calendars,
            MasterDataApi masterData,
            PlatformApi platform) {
        this.assignments = assignments;
        this.staff = staff;
        this.calendars = calendars;
        this.masterData = masterData;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('hr.shift-assignment:read')")
    @Transactional(readOnly = true)
    public Page<ShiftAssignment> page(@Nullable UUID employeeId, Pageable pageable) {
        return assignments.search(employeeId, pageable);
    }

    @PreAuthorize("hasAuthority('hr.shift-assignment:read')")
    @Transactional(readOnly = true)
    public ShiftAssignment get(UUID id) {
        return find(id);
    }

    /** @throws BusinessException {@code TIME_CLOCK_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('hr.shift-assignment:create')")
    @Transactional
    public ShiftAssignment create(UUID employeeId, UUID shiftId, LocalDate from, @Nullable LocalDate to) {
        lockInScope(CREATE, employeeId);
        requireValid(violations(employeeId, shiftId, new DatePeriod(from, to), null));
        return saved(new ShiftAssignment(employeeId, shiftId, from, to));
    }

    @PreAuthorize("hasAuthority('hr.shift-assignment:update')")
    @Transactional
    public ShiftAssignment update(UUID id, long expectedVersion, UUID shiftId, LocalDate from, @Nullable LocalDate to) {
        ShiftAssignment assignment = find(id);
        lockInScope(UPDATE, assignment.getEmployeeId());
        ETags.requireVersion(assignment, expectedVersion);
        requireValid(violations(assignment.getEmployeeId(), shiftId, new DatePeriod(from, to), id));
        assignment.change(shiftId, from, to);
        return saved(assignment);
    }

    @PreAuthorize("hasAuthority('hr.shift-assignment:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        ShiftAssignment assignment = find(id);
        lockInScope(UPDATE, assignment.getEmployeeId());
        ETags.requireVersion(assignment, expectedVersion);
        assignments.delete(assignment);
        assignments.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Lỗi của một dòng phân ca; {@code self} là dòng đang sửa, trống khi thêm mới. */
    List<FieldViolation> violations(UUID employeeId, UUID shiftId, DatePeriod period, @Nullable UUID self) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!staff.of(List.of(employeeId)).containsKey(employeeId)) {
            violations.add(new FieldViolation("employeeId", "Không có nhân viên này."));
        }
        ShiftHours shift = calendars.shifts().get(shiftId);
        if (shift == null || !shift.active()) {
            violations.add(new FieldViolation("shiftId", "Không có ca này hoặc ca đã ngừng dùng."));
        }
        if (!period.ordered()) {
            violations.add(new FieldViolation("toDate", "Ngày cuối không trước ngày đầu."));
        } else if (assignments.findByEmployeeId(employeeId).stream()
                .anyMatch(other -> !other.requireId().equals(self)
                        && period.overlaps(new DatePeriod(other.getFromDate(), other.getToDate())))) {
            violations.add(new FieldViolation(
                    "fromDate", "Nhân viên đã được phân ca trong khoảng ngày đó; sửa hoặc đóng dòng cũ trước."));
        }
        return violations;
    }

    private void lockInScope(String permission, UUID employeeId) {
        Staff employee = staff.lock(employeeId)
                .orElseThrow(() -> invalid(List.of(new FieldViolation("employeeId", "Không có nhân viên này."))));
        masterData.requireWriteScope(permission, employee.orgUnitId(), "phân ca của đơn vị này");
    }

    private ShiftAssignment saved(ShiftAssignment assignment) {
        ShiftAssignment saved = assignments.saveAndFlush(assignment);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private ShiftAssignment find(UUID id) {
        return assignments
                .findById(id)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy dòng phân ca " + id));
    }

    private static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(HrErrorCode.TIME_CLOCK_INVALID, "Dòng phân ca không hợp lệ.", violations);
    }
}
