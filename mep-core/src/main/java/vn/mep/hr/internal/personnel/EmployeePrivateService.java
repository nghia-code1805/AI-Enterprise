package vn.mep.hr.internal.personnel;

import java.util.Optional;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;

/**
 * Dữ liệu cá nhân của nhân viên (ADR 0056): xem {@code hr.employee-private:read} (nhạy cảm), khai và sửa {@code :update} (cần đăng nhập
 * hai lớp). Mỗi nhân viên một bản; khai lần đầu khóa dòng nhân viên để hai người khai cùng lúc không sinh hai bản.
 */
@Service
public class EmployeePrivateService {

    private final EmployeePrivateRepository rows;
    private final EmployeeRepository employees;
    private final PlatformApi platform;

    EmployeePrivateService(EmployeePrivateRepository rows, EmployeeRepository employees, PlatformApi platform) {
        this.rows = rows;
        this.employees = employees;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('hr.employee-private:read')")
    @Transactional(readOnly = true)
    public EmployeePrivate get(UUID employeeId) {
        return require(employeeId);
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code PRIVATE_DATA_EXISTS} */
    @PreAuthorize("hasAuthority('hr.employee-private:update')")
    @Transactional
    public EmployeePrivate create(UUID employeeId, EmployeePrivate.Content content) {
        employees.requireLocked(employeeId);
        if (rows.ofEmployee(employeeId).isPresent()) {
            throw new BusinessException(
                    HrErrorCode.PRIVATE_DATA_EXISTS, "Nhân viên đã có dữ liệu cá nhân; sửa bản đang có.");
        }
        return saved(new EmployeePrivate(employeeId, content));
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('hr.employee-private:update')")
    @Transactional
    public EmployeePrivate update(UUID employeeId, long expectedVersion, EmployeePrivate.Content content) {
        EmployeePrivate row = require(employeeId);
        ETags.requireVersion(row, expectedVersion);
        row.change(content);
        return saved(row);
    }

    /** Cho mẫu nhập hồ sơ: khai mới, hoặc chỉ thay những trường tệp có giá trị. */
    @PreAuthorize("hasAuthority('hr.employee-private:update')")
    @Transactional
    public void merge(UUID employeeId, EmployeePrivate.Content given) {
        employees.requireLocked(employeeId);
        Optional<EmployeePrivate> existing = rows.ofEmployee(employeeId);
        if (existing.isEmpty()) {
            saved(new EmployeePrivate(employeeId, given));
            return;
        }
        EmployeePrivate row = existing.get();
        EmployeePrivate.Content old = row.content();
        row.change(new EmployeePrivate.Content(
                given.birthDate() == null ? old.birthDate() : given.birthDate(),
                given.idNo() == null ? old.idNo() : given.idNo(),
                given.idIssuedOn() == null ? old.idIssuedOn() : given.idIssuedOn(),
                given.idIssuedAt() == null ? old.idIssuedAt() : given.idIssuedAt(),
                given.taxCode() == null ? old.taxCode() : given.taxCode(),
                given.socialInsuranceNo() == null ? old.socialInsuranceNo() : given.socialInsuranceNo(),
                given.address() == null ? old.address() : given.address(),
                given.phone() == null ? old.phone() : given.phone()));
        saved(row);
    }

    private EmployeePrivate saved(EmployeePrivate row) {
        EmployeePrivate saved = rows.saveAndFlush(row);
        platform.notifyChange(EmployeeService.TOPIC, saved.getEmployeeId());
        return saved;
    }

    private EmployeePrivate require(UUID employeeId) {
        return rows.ofEmployee(employeeId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND,
                        "Không có nhân viên " + employeeId + " hoặc chưa khai dữ liệu cá nhân."));
    }
}
