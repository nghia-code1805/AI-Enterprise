package vn.mep.hr.internal.personnel;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Nhân viên của tenant hiện tại. Gọi trong transaction của service. */
interface EmployeeRepository extends JpaRepository<Employee, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Employee e where e.id = :id")
    Optional<Employee> findForUpdate(@Param("id") UUID id);

    @Query("select count(e) > 0 from Employee e where lower(e.code) = lower(:code)")
    boolean existsByCodeIgnoreCase(@Param("code") String code);

    /** Khóa dòng nhân viên tới hết transaction; không có thì {@code NOT_FOUND}. */
    default void requireLocked(UUID id) {
        if (findForUpdate(id).isEmpty()) {
            throw EmployeeService.notFound(id);
        }
    }

    @Query("select e from Employee e where lower(e.code) = lower(:code)")
    Optional<Employee> ofCode(@Param("code") String code);

    /** Nhân viên đã có ít nhất một hợp đồng được duyệt. */
    @Query(
            value = "select exists (select 1 from hr.contract where employee_id = :id and status = 'APPROVED')",
            nativeQuery = true)
    boolean hasApprovedContract(@Param("id") UUID id);

    @Query("""
            select e from Employee e where (:orgUnitId is null or e.orgUnitId = :orgUnitId)
                and (:status is null or e.status = :status)
            """)
    Page<Employee> search(
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("status") @Nullable EmployeeStatus status,
            Pageable pageable);
}
