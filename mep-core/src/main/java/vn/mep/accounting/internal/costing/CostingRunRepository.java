package vn.mep.accounting.internal.costing;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Chứng từ giá thành của tenant hiện tại. Gọi trong transaction của service. */
interface CostingRunRepository extends JpaRepository<CostingRun, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} (như {@code NettingVoucherRepository}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from CostingRun r where r.id = :id")
    Optional<CostingRun> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): đảo xếp hàng ở đây để hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CostingRun r where r.id = :id")
    Optional<CostingRun> findForUpdate(@Param("id") UUID id);

    Optional<CostingRun> findByReversalOfId(UUID reversalOfId);

    /** Số chứng từ chưa ghi sổ (kể cả phiếu đảo) có ngày trong {@code [from, to]}, để chặn khóa kỳ. */
    @Query("select count(r) from CostingRun r where r.docDate between :from and :to and r.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);

    Page<CostingRun> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<CostingRun> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /**
     * Số chứng từ giá thành còn hiệu lực có ngày trong {@code [from, to]}: chứng từ thường (không phải phiếu đảo) chưa bị đảo bằng phiếu
     * đảo đã ghi sổ. Nháp cũng tính, để một tháng không có hai chứng từ cùng lúc.
     */
    @Query("""
            select count(r) from CostingRun r
            where r.docDate between :from and :to and r.reversalOfId is null
              and not exists (select 1 from CostingRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    long countEffective(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);

    /** Số chứng từ giá thành còn hiệu lực ở các tháng sau ngày {@code date}: tháng trước không tính lại được khi tháng sau đã tính. */
    @Query("""
            select count(r) from CostingRun r
            where r.docDate > :date and r.reversalOfId is null
              and not exists (select 1 from CostingRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    long countEffectiveAfter(@Param("date") LocalDate date, @Param("posted") DocumentStatus posted);

    /** Ngày của chứng từ giá thành đã ghi sổ còn hiệu lực gần nhất trước {@code date}. */
    @Query("""
            select max(r.docDate) from CostingRun r
            where r.docDate < :date and r.reversalOfId is null and r.status = :posted
              and not exists (select 1 from CostingRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    Optional<LocalDate> lastPostedBefore(@Param("date") LocalDate date, @Param("posted") DocumentStatus posted);
}
