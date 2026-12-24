package vn.mep.hr.internal.leave;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Đơn nghỉ của tenant hiện tại. Gọi trong transaction của service. */
interface LeaveRequestRepository extends JpaRepository<LeaveRequest, UUID> {

    /** Đơn đang có hiệu lực (đã duyệt, chưa bị hủy) của các nhân viên chạm khoảng ngày, theo ngày bắt đầu. */
    @Query("""
            select r from LeaveRequest r
            where r.employeeId in :employeeIds and r.fromDate <= :to and r.toDate >= :from
              and r.reversalOfId is null and r.status = vn.mep.platform.kernel.DocumentStatus.APPROVED
              and not exists (select 1 from LeaveRequest c where c.reversalOfId = r.id
                              and c.status = vn.mep.platform.kernel.DocumentStatus.APPROVED)
            order by r.fromDate
            """)
    List<LeaveRequest> effective(
            @Param("employeeIds") Collection<UUID> employeeIds,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to);

    Optional<LeaveRequest> findByReversalOfId(UUID reversalOfId);

    @Query("""
            select r from LeaveRequest r
            where (:employeeId is null or r.employeeId = :employeeId) and (:status is null or r.status = :status)
              and r.fromDate <= :to and r.toDate >= :from
            """)
    Page<LeaveRequest> search(
            @Param("employeeId") @Nullable UUID employeeId,
            @Param("status") @Nullable DocumentStatus status,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Pageable pageable);

    /** Số ngày phép năm của các đơn đang có hiệu lực trong khoảng. */
    default BigDecimal annualDays(UUID employeeId, LocalDate from, LocalDate to) {
        return effective(List.of(employeeId), from, to).stream()
                .map(LeaveRequest::content)
                .filter(content -> content.leaveType() == LeaveType.ANNUAL)
                .map(LeaveRequest.Content::days)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
