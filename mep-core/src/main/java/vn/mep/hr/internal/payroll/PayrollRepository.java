package vn.mep.hr.internal.payroll;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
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

/** Bảng lương của tenant hiện tại. Gọi trong transaction của service. */
interface PayrollRepository extends JpaRepository<Payroll, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa số nhập phải đổi {@code ETag}); chưa được nạp trong transaction này. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select p from Payroll p where p.id = :id")
    Optional<Payroll> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payroll p where p.id = :id")
    Optional<Payroll> findForUpdate(@Param("id") UUID id);

    /** Id các bảng lương thường của pháp nhân và tháng, chưa bị đảo, ở mọi trạng thái. */
    @Query("""
            select p.id from Payroll p
            where p.orgUnitId = :orgUnitId and p.payMonth = :month and p.reversalOfId is null
              and not exists (select 1 from Payroll r where r.reversalOfId = p.id
                              and r.status = vn.mep.platform.kernel.DocumentStatus.POSTED)
            """)
    List<UUID> effectiveIds(@Param("orgUnitId") UUID orgUnitId, @Param("month") LocalDate month);

    @Query("select p.id from Payroll p where p.reversalOfId = :originalId")
    Optional<UUID> findReversalId(@Param("originalId") UUID originalId);

    @Query("""
            select p from Payroll p
            where p.payMonth between :from and :to and (:orgUnitId is null or p.orgUnitId = :orgUnitId)
              and (:status is null or p.status = :status)
            """)
    Page<Payroll> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("status") @Nullable DocumentStatus status,
            Pageable pageable);
}
