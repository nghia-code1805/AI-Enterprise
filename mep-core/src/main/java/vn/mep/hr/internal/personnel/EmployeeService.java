package vn.mep.hr.internal.personnel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.personnel.Employee.Employment;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TenantContext;

/**
 * Nhân viên tối thiểu (ADR 0054): xem ({@code hr.employee:read}), tạo ({@code :create}), sửa và cho nghỉ ({@code :update}). Không xóa.
 * Đơn vị phải đang dùng khi tạo, khi chuyển đơn vị và khi cho làm lại. Người đã có hợp đồng được duyệt thì phải có ngày nghỉ việc mới
 * chuyển sang đã nghỉ, vì hợp đồng tính lương tới đúng ngày đó.
 */
@Service
public class EmployeeService {

    static final String TOPIC = "hr.employee";

    private final EmployeeRepository employees;
    private final OrgUnitDirectory orgUnits;
    private final JdbcClient jdbc;
    private final PlatformApi platform;

    EmployeeService(EmployeeRepository employees, OrgUnitDirectory orgUnits, JdbcClient jdbc, PlatformApi platform) {
        this.employees = employees;
        this.orgUnits = orgUnits;
        this.jdbc = jdbc;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('hr.employee:read')")
    @Transactional(readOnly = true)
    public Page<Employee> page(@Nullable UUID orgUnitId, @Nullable EmployeeStatus status, Pageable pageable) {
        return employees.search(orgUnitId, status, pageable);
    }

    @PreAuthorize("hasAuthority('hr.employee:read')")
    @Transactional(readOnly = true)
    public Employee get(UUID id) {
        return employees.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Như {@link #create(String, String, UUID, Employment)}, chưa khai phần tính lương. */
    @PreAuthorize("hasAuthority('hr.employee:create')")
    @Transactional
    public Employee create(String code, String fullName, UUID orgUnitId) {
        return create(code, fullName, orgUnitId, Employment.NONE);
    }

    /** @throws BusinessException {@code EMPLOYEE_CODE_TAKEN}, {@code EMPLOYEE_INVALID} */
    @PreAuthorize("hasAuthority('hr.employee:create')")
    @Transactional
    public Employee create(String code, String fullName, UUID orgUnitId, Employment employment) {
        // Khóa theo tenant: hai người tạo cùng mã cùng lúc thì người sau nhận mã lỗi nghiệp vụ, không phải lỗi ràng
        // buộc.
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", TOPIC)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
        if (employees.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(HrErrorCode.EMPLOYEE_CODE_TAKEN, "Mã nhân viên \"" + code + "\" đã được dùng.");
        }
        requireActiveOrgUnit(orgUnitId);
        requireValid(employment, false);
        Employee saved = employees.saveAndFlush(new Employee(code, fullName, orgUnitId, employment));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /** @throws BusinessException {@code EMPLOYEE_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('hr.employee:update')")
    @Transactional
    public Employee update(
            UUID id,
            long expectedVersion,
            String fullName,
            UUID orgUnitId,
            EmployeeStatus status,
            Employment employment) {
        Employee employee = employees.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(employee, expectedVersion);
        boolean rehired = status == EmployeeStatus.ACTIVE && employee.getStatus() == EmployeeStatus.INACTIVE;
        if (rehired || !employee.getOrgUnitId().equals(orgUnitId)) {
            requireActiveOrgUnit(orgUnitId);
        }
        requireValid(employment, status == EmployeeStatus.INACTIVE && employees.hasApprovedContract(id));
        employee.update(fullName, orgUnitId, status, employment);
        Employee saved = employees.saveAndFlush(employee);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    private void requireActiveOrgUnit(UUID orgUnitId) {
        if (!orgUnits.existsActive(orgUnitId)) {
            throw new BusinessException(
                    HrErrorCode.EMPLOYEE_INVALID,
                    "Nhân viên không hợp lệ.",
                    List.of(new FieldViolation("orgUnitId", "Đơn vị không có trong doanh nghiệp hoặc đã ngừng dùng.")));
        }
    }

    private static void requireValid(Employment employment, boolean leaveDateRequired) {
        List<FieldViolation> violations = new ArrayList<>();
        if (employment.leaveDate() == null) {
            if (leaveDateRequired) {
                violations.add(new FieldViolation(
                        "leaveDate", "Nhân viên đã có hợp đồng: ghi ngày nghỉ việc để lương dừng đúng ngày."));
            }
        } else if (employment.hireDate() != null && employment.leaveDate().isBefore(employment.hireDate())) {
            violations.add(new FieldViolation("leaveDate", "Ngày nghỉ việc không được trước ngày vào làm."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(HrErrorCode.EMPLOYEE_INVALID, "Nhân viên không hợp lệ.", violations);
        }
    }

    static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy nhân viên " + id);
    }
}
