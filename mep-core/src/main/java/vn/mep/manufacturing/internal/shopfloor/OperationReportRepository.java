package vn.mep.manufacturing.internal.shopfloor;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Phiếu báo công đoạn của tenant hiện tại. Gọi trong transaction của service. */
interface OperationReportRepository extends JpaRepository<OperationReport, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của phiếu). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from OperationReport r where r.id = :id")
    Optional<OperationReport> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OperationReport r where r.id = :id")
    Optional<OperationReport> findForUpdate(@Param("id") UUID id);

    Optional<OperationReport> findByReversalOfId(UUID reversalOfId);

    /** Phiếu thường của cùng phân xưởng, ngày, ca mà chưa có phiếu đảo đã ghi sổ. */
    @Query("""
            select r from OperationReport r
            where r.orgUnitId = :orgUnitId and r.docDate = :docDate and lower(r.shift) = lower(:shift) and r.reversalOfId is null
              and not exists (select 1 from OperationReport v where v.reversalOfId = r.id and v.status = :posted)
            """)
    List<OperationReport> findEffective(
            @Param("orgUnitId") UUID orgUnitId,
            @Param("docDate") LocalDate docDate,
            @Param("shift") String shift,
            @Param("posted") DocumentStatus posted);

    Page<OperationReport> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<OperationReport> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);
}
