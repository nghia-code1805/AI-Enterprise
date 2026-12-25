package vn.mep.hr.internal.timeclock;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Phân ca của tenant hiện tại. Gọi trong transaction của service. */
interface ShiftAssignmentRepository extends JpaRepository<ShiftAssignment, UUID> {

    @Query("select a from ShiftAssignment a where (:employeeId is null or a.employeeId = :employeeId)")
    Page<ShiftAssignment> search(@Param("employeeId") @Nullable UUID employeeId, Pageable pageable);

    List<ShiftAssignment> findByEmployeeId(UUID employeeId);

    /** Dòng phân ca của các nhân viên chạm {@code [from, to]}. */
    @Query("""
            select a from ShiftAssignment a
            where a.employeeId in :employees and a.fromDate <= :to and (a.toDate is null or a.toDate >= :from)
            """)
    List<ShiftAssignment> ofEmployees(
            @Param("employees") Collection<UUID> employees, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
