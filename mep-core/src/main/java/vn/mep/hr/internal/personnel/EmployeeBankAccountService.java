package vn.mep.hr.internal.personnel;

import java.time.Clock;
import java.util.List;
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
 * Tài khoản nhận lương (ADR 0056): xem {@code hr.employee-bank-account:read} (nhạy cảm), ghi {@code :update} (cần đăng nhập hai lớp). Mọi
 * thao tác ghi khóa dòng nhân viên, nên "tối đa một tài khoản đang dùng" đúng cả khi hai người ghi cùng lúc. Người đã nghỉ vẫn sửa
 * được, vì còn lương tháng cuối.
 */
@Service
public class EmployeeBankAccountService {

    private final EmployeeBankAccountRepository accounts;
    private final EmployeeRepository employees;
    private final PlatformApi platform;
    private final Clock clock;

    EmployeeBankAccountService(
            EmployeeBankAccountRepository accounts, EmployeeRepository employees, PlatformApi platform, Clock clock) {
        this.accounts = accounts;
        this.employees = employees;
        this.platform = platform;
        this.clock = clock;
    }

    /** Mọi tài khoản của nhân viên, mới nhất trước, kể cả đã ngừng dùng. */
    @PreAuthorize("hasAuthority('hr.employee-bank-account:read')")
    @Transactional(readOnly = true)
    public List<EmployeeBankAccount> list(UUID employeeId) {
        if (!employees.existsById(employeeId)) {
            throw EmployeeService.notFound(employeeId);
        }
        return accounts.ofEmployee(employeeId);
    }

    @PreAuthorize("hasAuthority('hr.employee-bank-account:read')")
    @Transactional(readOnly = true)
    public EmployeeBankAccount get(UUID employeeId, UUID id) {
        return owned(employeeId, id);
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code BANK_ACCOUNT_EXISTS} */
    @PreAuthorize("hasAuthority('hr.employee-bank-account:update')")
    @Transactional
    public EmployeeBankAccount create(UUID employeeId, EmployeeBankAccount.Details details) {
        employees.requireLocked(employeeId);
        if (accounts.inUse(employeeId).isPresent()) {
            throw exists();
        }
        return saved(new EmployeeBankAccount(employeeId, details, clock.instant()));
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code BANK_ACCOUNT_EXISTS} */
    @PreAuthorize("hasAuthority('hr.employee-bank-account:update')")
    @Transactional
    public EmployeeBankAccount update(
            UUID employeeId,
            UUID id,
            long expectedVersion,
            EmployeeBankAccount.Details details,
            EmployeeStatus status) {
        employees.requireLocked(employeeId);
        EmployeeBankAccount account = owned(employeeId, id);
        ETags.requireVersion(account, expectedVersion);
        if (status == EmployeeStatus.ACTIVE && account.getStatus() == EmployeeStatus.INACTIVE) {
            if (accounts.inUse(employeeId).isPresent()) {
                throw exists();
            }
        }
        account.change(details, status, clock.instant());
        return saved(account);
    }

    /** Cho mẫu nhập hồ sơ: sửa tài khoản đang dùng, chưa có thì thêm. */
    @PreAuthorize("hasAuthority('hr.employee-bank-account:update')")
    @Transactional
    public void put(UUID employeeId, EmployeeBankAccount.Details details) {
        employees.requireLocked(employeeId);
        EmployeeBankAccount account = accounts.inUse(employeeId).orElse(null);
        if (account == null) {
            saved(new EmployeeBankAccount(employeeId, details, clock.instant()));
        } else {
            account.change(details, EmployeeStatus.ACTIVE, clock.instant());
            saved(account);
        }
    }

    private EmployeeBankAccount saved(EmployeeBankAccount account) {
        EmployeeBankAccount saved = accounts.saveAndFlush(account);
        platform.notifyChange(EmployeeService.TOPIC, saved.getEmployeeId());
        return saved;
    }

    private EmployeeBankAccount owned(UUID employeeId, UUID id) {
        return accounts.findById(id)
                .filter(account -> account.getEmployeeId().equals(employeeId))
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy tài khoản " + id + " của nhân viên."));
    }

    private static BusinessException exists() {
        return new BusinessException(
                HrErrorCode.BANK_ACCOUNT_EXISTS,
                "Nhân viên đã có tài khoản nhận lương đang dùng; sửa hoặc ngừng dùng tài khoản đó trước.");
    }
}
