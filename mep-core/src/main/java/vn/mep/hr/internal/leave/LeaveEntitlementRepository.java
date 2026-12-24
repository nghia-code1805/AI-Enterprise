package vn.mep.hr.internal.leave;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Phép năm của tenant hiện tại. Gọi trong transaction của service. */
interface LeaveEntitlementRepository extends JpaRepository<LeaveEntitlement, UUID> {

    Optional<LeaveEntitlement> findByEmployeeIdAndLeaveYear(UUID employeeId, int leaveYear);

    @Query("""
            select e from LeaveEntitlement e
            where e.leaveYear = :year and (:employeeId is null or e.employeeId = :employeeId)
            """)
    Page<LeaveEntitlement> search(
            @Param("year") int year, @Param("employeeId") @Nullable UUID employeeId, Pageable pageable);
}
