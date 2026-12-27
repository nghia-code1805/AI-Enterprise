package vn.mep.accounting.internal.asset;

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

/** Chứng từ chạy khấu hao của tenant hiện tại. Gọi trong transaction của service. */
interface DepreciationRunRepository extends JpaRepository<DepreciationRun, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} (như {@code NettingVoucherRepository}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from DepreciationRun r where r.id = :id")
    Optional<DepreciationRun> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): đảo xếp hàng ở đây để hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from DepreciationRun r where r.id = :id")
    Optional<DepreciationRun> findForUpdate(@Param("id") UUID id);

    Optional<DepreciationRun> findByReversalOfId(UUID reversalOfId);

    Page<DepreciationRun> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<DepreciationRun> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /**
     * Số chứng từ khấu hao còn hiệu lực của tháng: chứng từ thường (không phải phiếu đảo) chưa bị đảo bằng phiếu đảo đã ghi sổ. Nháp
     * cũng tính, để một tháng không có hai chứng từ cùng lúc.
     */
    @Query("""
            select count(r) from DepreciationRun r
            where r.periodYear = :year and r.periodMonth = :month and r.reversalOfId is null
              and not exists (select 1 from DepreciationRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    long countEffective(@Param("year") int year, @Param("month") int month, @Param("posted") DocumentStatus posted);

    /** Thẻ trong {@code ids} có khấu hao đang hiệu lực của tháng sau {@code month} ({@code năm × 12 + tháng}). */
    @Query("""
            select distinct l.fixedAssetId from DepreciationRunLine l join l.depreciationRun r
            where l.fixedAssetId in :ids and r.status = :posted and r.reversalOfId is null
              and r.periodYear * 12 + r.periodMonth > :month
              and not exists (select 1 from DepreciationRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    List<UUID> findDepreciatedAfter(
            @Param("ids") Collection<UUID> ids, @Param("month") int month, @Param("posted") DocumentStatus posted);

    /** Tháng mới nhất ({@code năm × 12 + tháng}) có chứng từ khấu hao đã ghi sổ và chưa bị đảo. */
    @Query("""
            select max(r.periodYear * 12 + r.periodMonth) from DepreciationRun r
            where r.status = :posted and r.reversalOfId is null
              and not exists (select 1 from DepreciationRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    Optional<Integer> latestEffectiveMonth(@Param("posted") DocumentStatus posted);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(r) from DepreciationRun r where r.docDate between :from and :to and r.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
