package vn.mep.accounting.internal.closing;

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

/** Chứng từ kết chuyển của tenant hiện tại. Gọi trong transaction của service. */
interface ClosingRunRepository extends JpaRepository<ClosingRun, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} (như {@code NettingVoucherRepository}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from ClosingRun r where r.id = :id")
    Optional<ClosingRun> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): đảo xếp hàng ở đây để hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ClosingRun r where r.id = :id")
    Optional<ClosingRun> findForUpdate(@Param("id") UUID id);

    Optional<ClosingRun> findByReversalOfId(UUID reversalOfId);

    Page<ClosingRun> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<ClosingRun> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /**
     * Số chứng từ chưa ghi sổ (kể cả phiếu đảo) của tháng: mỗi tháng chỉ một chứng từ đang làm, để hai chứng từ không cùng kết chuyển
     * một số dư.
     */
    @Query("""
            select count(r) from ClosingRun r
            where r.periodYear = :year and r.periodMonth = :month and r.status <> :posted
            """)
    long countUnposted(@Param("year") int year, @Param("month") int month, @Param("posted") DocumentStatus posted);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(r) from ClosingRun r where r.docDate between :from and :to and r.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
