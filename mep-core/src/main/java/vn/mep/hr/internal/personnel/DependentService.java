package vn.mep.hr.internal.personnel;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TenantContext;

/**
 * Người phụ thuộc: xem {@code hr.dependent:read}, thêm, sửa, xóa {@code :update}. Một người chỉ được giảm trừ một lần trong mỗi tháng,
 * kiểm trên mọi nhân viên của doanh nghiệp dưới một khóa theo tenant. Mã số thuế và số giấy tờ chỉ hiện với người giữ
 * {@code hr.employee-private:read} ({@link #identityVisible}).
 */
@Service
public class DependentService {

    private static final String LOCK = "hr.dependent";
    private static final LocalDate OPEN_ENDED = LocalDate.of(9999, 12, 1);
    private static final UUID NONE = new UUID(0L, 0L);

    private final DependentRepository dependents;
    private final EmployeeRepository employees;
    private final JdbcClient jdbc;
    private final PlatformApi platform;

    DependentService(
            DependentRepository dependents, EmployeeRepository employees, JdbcClient jdbc, PlatformApi platform) {
        this.dependents = dependents;
        this.employees = employees;
        this.jdbc = jdbc;
        this.platform = platform;
    }

    /** Người gọi hiện tại xem được mã số thuế, số giấy tờ; không có người dùng (worker) thì có. */
    static boolean identityVisible() {
        return CurrentUser.current()
                .map(user -> user.hasPermission("hr.employee-private:read"))
                .orElse(true);
    }

    @PreAuthorize("hasAuthority('hr.dependent:read')")
    @Transactional(readOnly = true)
    public List<Dependent> list(UUID employeeId) {
        requireEmployee(employeeId);
        return dependents.ofEmployee(employeeId);
    }

    @PreAuthorize("hasAuthority('hr.dependent:read')")
    @Transactional(readOnly = true)
    public Dependent get(UUID employeeId, UUID id) {
        return owned(employeeId, id);
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code DEPENDENT_INVALID} */
    @PreAuthorize("hasAuthority('hr.dependent:update')")
    @Transactional
    public Dependent create(UUID employeeId, Dependent.Content content) {
        lock();
        requireEmployee(employeeId);
        requireValid(content, null);
        return saved(new Dependent(employeeId, content));
    }

    /**
     * Thay cả nội dung. Người không xem được giấy tờ mà gửi trống cả hai số thì giữ số đang có, để sửa tháng hay họ tên không xóa mất
     * thứ họ không nhìn thấy.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code DEPENDENT_INVALID}
     */
    @PreAuthorize("hasAuthority('hr.dependent:update')")
    @Transactional
    public Dependent update(UUID employeeId, UUID id, long expectedVersion, Dependent.Content content) {
        lock();
        Dependent dependent = owned(employeeId, id);
        ETags.requireVersion(dependent, expectedVersion);
        Dependent.Content next = content;
        if (content.taxCode() == null && content.idNo() == null && !identityVisible()) {
            Dependent.Content old = dependent.content();
            next = new Dependent.Content(
                    content.fullName(),
                    content.relationship(),
                    old.taxCode(),
                    old.idNo(),
                    content.fromMonth(),
                    content.toMonth());
        }
        requireValid(next, id);
        dependent.change(next);
        return saved(dependent);
    }

    /** Xóa dòng khai nhầm; người hết phụ thuộc thì ghi {@code toMonth}. */
    @PreAuthorize("hasAuthority('hr.dependent:update')")
    @Transactional
    public void delete(UUID employeeId, UUID id, long expectedVersion) {
        lock();
        Dependent dependent = owned(employeeId, id);
        ETags.requireVersion(dependent, expectedVersion);
        dependents.delete(dependent);
        dependents.flush();
        platform.notifyChange(EmployeeService.TOPIC, employeeId);
    }

    /** Lỗi của một nội dung; {@code self} là dòng đang sửa, trống khi thêm mới. */
    List<FieldViolation> violations(Dependent.Content content, @Nullable UUID self) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.taxCode() == null && content.idNo() == null) {
            violations.add(new FieldViolation("taxCode", "Ghi mã số thuế hoặc số giấy tờ của người phụ thuộc."));
        }
        LocalDate to = content.toMonth();
        if (content.fromMonth().getDayOfMonth() != 1) {
            violations.add(new FieldViolation("fromMonth", "Tháng ghi bằng ngày đầu tháng."));
        }
        if (to != null && to.getDayOfMonth() != 1) {
            violations.add(new FieldViolation("toMonth", "Tháng ghi bằng ngày đầu tháng."));
        } else if (to != null && to.isBefore(content.fromMonth())) {
            violations.add(new FieldViolation("toMonth", "Tháng cuối không được trước tháng đầu."));
        }
        if (violations.isEmpty()
                && !dependents
                        .overlapping(
                                self == null ? NONE : self,
                                content.taxCode() == null ? "" : content.taxCode(),
                                content.idNo() == null ? "" : content.idNo(),
                                content.fromMonth(),
                                to == null ? OPEN_ENDED : to)
                        .isEmpty()) {
            violations.add(new FieldViolation(
                    "fromMonth",
                    "Người này đã được tính giảm trừ ở nhân viên này hoặc nhân viên khác trong khoảng tháng đó."));
        }
        return violations;
    }

    private void requireValid(Dependent.Content content, @Nullable UUID self) {
        List<FieldViolation> violations = violations(content, self);
        if (!violations.isEmpty()) {
            throw new BusinessException(HrErrorCode.DEPENDENT_INVALID, "Người phụ thuộc không hợp lệ.", violations);
        }
    }

    private void lock() {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", LOCK)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }

    private void requireEmployee(UUID employeeId) {
        if (!employees.existsById(employeeId)) {
            throw EmployeeService.notFound(employeeId);
        }
    }

    private Dependent saved(Dependent dependent) {
        Dependent saved = dependents.saveAndFlush(dependent);
        platform.notifyChange(EmployeeService.TOPIC, saved.getEmployeeId());
        return saved;
    }

    private Dependent owned(UUID employeeId, UUID id) {
        return dependents
                .findById(id)
                .filter(dependent -> dependent.getEmployeeId().equals(employeeId))
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy người phụ thuộc " + id + " của nhân viên."));
    }
}
