package vn.mep.hr.internal.payout;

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

/** Đợt chi lương của tenant hiện tại. Gọi trong transaction của service. */
interface SalaryPayoutRepository extends JpaRepository<SalaryPayout, UUID> {

    /** Khóa và tăng phiên bản ngay: đổi dòng cũng đổi {@code ETag} của đợt. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select p from SalaryPayout p where p.id = :id")
    Optional<SalaryPayout> findForChange(@Param("id") UUID id);

    @Query("""
            select p from SalaryPayout p
            where (:payrollId is null or p.payrollId = :payrollId) and (:orgUnitId is null or p.orgUnitId = :orgUnitId)
              and (:status is null or p.status = :status)
            """)
    Page<SalaryPayout> search(
            @Param("payrollId") @Nullable UUID payrollId,
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("status") SalaryPayout.@Nullable PayoutStatus status,
            Pageable pageable);
}
