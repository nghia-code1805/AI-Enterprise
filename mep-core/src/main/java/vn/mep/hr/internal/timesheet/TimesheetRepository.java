package vn.mep.hr.internal.timesheet;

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

/** Bảng công của tenant hiện tại. Gọi trong transaction của service. */
interface TimesheetRepository extends JpaRepository<Timesheet, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của bảng công). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select t from Timesheet t where t.id = :id")
    Optional<Timesheet> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Timesheet t where t.id = :id")
    Optional<Timesheet> findForUpdate(@Param("id") UUID id);

    Optional<Timesheet> findByReversalOfId(UUID reversalOfId);

    /** Phần cần biết của bảng công còn hiệu lực. */
    interface Effective {
        UUID getId();

        DocumentStatus getStatus();

        @Nullable
        String getDocNo();
    }

    /**
     * Bảng công thường của đơn vị và tháng, ở mọi trạng thái, chưa bị đảo. Không trả thực thể: thực thể đã nạp sẵn trong transaction thì
     * {@link #findForLineEdit} không tăng phiên bản nữa.
     */
    @Query("""
            select t.id as id, t.status as status, t.docNo as docNo from Timesheet t
            where t.orgUnitId = :orgUnitId and t.workMonth = :month and t.reversalOfId is null
              and not exists (select 1 from Timesheet r where r.reversalOfId = t.id
                              and r.status = vn.mep.platform.kernel.DocumentStatus.POSTED)
            """)
    Optional<Effective> findEffective(@Param("orgUnitId") UUID orgUnitId, @Param("month") LocalDate month);

    @Query("""
            select t from Timesheet t
            where t.workMonth between :from and :to and (:orgUnitId is null or t.orgUnitId = :orgUnitId)
              and (:status is null or t.status = :status)
            """)
    Page<Timesheet> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("status") @Nullable DocumentStatus status,
            Pageable pageable);
}
