package vn.mep.hr.internal.pin;

import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/** Cấp và thu hồi PIN ở trạm ({@code hr.employee-pin:update}, đăng nhập hai lớp), theo phạm vi đơn vị của nhân viên. */
@Service
@PreAuthorize("hasAuthority('hr.employee-pin:update')")
public class EmployeePinService {

    private static final String UPDATE = "hr.employee-pin:update";

    private final WorkerPins workerPins;
    private final EmployeePinRepository pins;
    private final StaffDirectory staff;
    private final MasterDataApi masterData;

    EmployeePinService(
            WorkerPins workerPins, EmployeePinRepository pins, StaffDirectory staff, MasterDataApi masterData) {
        this.workerPins = workerPins;
        this.pins = pins;
        this.staff = staff;
        this.masterData = masterData;
    }

    /**
     * Cấp PIN mới; công nhân phải đổi ở trạm trước khi ghi việc.
     *
     * @return PIN, chỉ có ở đây: hệ thống không giữ lại
     * @throws BusinessException {@code NOT_FOUND}, {@code FORBIDDEN}, {@code PIN_INVALID} khi nhân viên đã nghỉ
     */
    @Transactional
    public String issue(UUID employeeId) {
        if (!inScope(employeeId).active()) {
            throw new BusinessException(HrErrorCode.PIN_INVALID, "Nhân viên đã nghỉ việc nên không cấp PIN.");
        }
        return workerPins.issue(employeeId);
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code FORBIDDEN} */
    @Transactional
    public void revoke(UUID employeeId) {
        inScope(employeeId);
        pins.delete(pins.findForUpdate(employeeId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Nhân viên này chưa có PIN.")));
    }

    private StaffDirectory.Staff inScope(UUID employeeId) {
        StaffDirectory.Staff member = staff.lock(employeeId)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy nhân viên " + employeeId));
        masterData.requireWriteScope(UPDATE, member.orgUnitId(), "PIN của nhân viên đơn vị này");
        return member;
    }
}
