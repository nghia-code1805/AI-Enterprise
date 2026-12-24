package vn.mep.hr.internal.leave;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Đơn nghỉ đang có hiệu lực, cho bảng công. Không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class LeaveRequests {

    private final LeaveRequestRepository requests;

    LeaveRequests(LeaveRequestRepository requests) {
        this.requests = requests;
    }

    /** Đơn đã duyệt và chưa bị hủy của các nhân viên chạm khoảng {@code [from, to]}. */
    public List<LeaveRequest> effective(Collection<UUID> employeeIds, LocalDate from, LocalDate to) {
        return employeeIds.isEmpty() ? List.of() : requests.effective(employeeIds, from, to);
    }
}
