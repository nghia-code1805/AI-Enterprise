package vn.mep.hr.internal.payout;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Tạm ứng của tenant hiện tại. Gọi trong transaction của service. */
interface SalaryAdvanceRepository extends JpaRepository<SalaryAdvance, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag}); chưa được nạp trong transaction này. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select a from SalaryAdvance a where a.id = :id")
    Optional<SalaryAdvance> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from SalaryAdvance a where a.id = :id")
    Optional<SalaryAdvance> findForUpdate(@Param("id") UUID id);

    @Query("""
            select a from SalaryAdvance a
            where a.docDate between :from and :to and (:orgUnitId is null or a.orgUnitId = :orgUnitId)
              and (:status is null or a.status = :status)
            """)
    Page<SalaryAdvance> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("status") @Nullable DocumentStatus status,
            Pageable pageable);
}
