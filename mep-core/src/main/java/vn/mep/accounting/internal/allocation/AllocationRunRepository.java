package vn.mep.accounting.internal.allocation;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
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

/** Chứng từ chạy phân bổ của tenant hiện tại. Gọi trong transaction của service. */
interface AllocationRunRepository extends JpaRepository<AllocationRun, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} (như {@code NettingVoucherRepository}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from AllocationRun r where r.id = :id")
    Optional<AllocationRun> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): đảo xếp hàng ở đây để hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AllocationRun r where r.id = :id")
    Optional<AllocationRun> findForUpdate(@Param("id") UUID id);

    Optional<AllocationRun> findByReversalOfId(UUID reversalOfId);

    Page<AllocationRun> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<AllocationRun> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /**
     * Số chứng từ phân bổ còn hiệu lực của tháng: chứng từ thường (không phải phiếu đảo) chưa bị đảo bằng phiếu đảo đã ghi sổ. Nháp
     * cũng tính, để một tháng không có hai chứng từ cùng lúc.
     */
    @Query("""
            select count(r) from AllocationRun r
            where r.periodYear = :year and r.periodMonth = :month and r.reversalOfId is null
              and not exists (select 1 from AllocationRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    long countEffective(@Param("year") int year, @Param("month") int month, @Param("posted") DocumentStatus posted);

    /** Thẻ trong {@code ids} có phân bổ đang hiệu lực của tháng sau {@code month} ({@code năm × 12 + tháng}). */
    @Query("""
            select distinct l.deferredExpenseId from AllocationRunLine l join l.allocationRun r
            where l.deferredExpenseId in :ids and r.status = :posted and r.reversalOfId is null
              and r.periodYear * 12 + r.periodMonth > :month
              and not exists (select 1 from AllocationRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    List<UUID> findAllocatedAfter(
            @Param("ids") Collection<UUID> ids, @Param("month") int month, @Param("posted") DocumentStatus posted);

    /** Tháng mới nhất ({@code năm × 12 + tháng}) có chứng từ phân bổ đã ghi sổ và chưa bị đảo. */
    @Query("""
            select max(r.periodYear * 12 + r.periodMonth) from AllocationRun r
            where r.status = :posted and r.reversalOfId is null
              and not exists (select 1 from AllocationRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    Optional<Integer> latestEffectiveMonth(@Param("posted") DocumentStatus posted);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(r) from AllocationRun r where r.docDate between :from and :to and r.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
