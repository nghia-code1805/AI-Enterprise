package vn.mep.accounting.internal.vat;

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

/** Chứng từ khấu trừ thuế GTGT của tenant hiện tại. Gọi trong transaction của service. */
interface VatDeductionRunRepository extends JpaRepository<VatDeductionRun, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} (như {@code NettingVoucherRepository}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from VatDeductionRun r where r.id = :id")
    Optional<VatDeductionRun> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): đảo xếp hàng ở đây để hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from VatDeductionRun r where r.id = :id")
    Optional<VatDeductionRun> findForUpdate(@Param("id") UUID id);

    Optional<VatDeductionRun> findByReversalOfId(UUID reversalOfId);

    Page<VatDeductionRun> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<VatDeductionRun> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /**
     * Số chứng từ khấu trừ còn hiệu lực của tháng: chứng từ thường (không phải phiếu đảo) chưa bị đảo bằng phiếu đảo đã ghi sổ. Nháp
     * cũng tính, để một tháng không có hai chứng từ cùng lúc.
     */
    @Query("""
            select count(r) from VatDeductionRun r
            where r.periodYear = :year and r.periodMonth = :month and r.reversalOfId is null
              and not exists (select 1 from VatDeductionRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    long countEffective(@Param("year") int year, @Param("month") int month, @Param("posted") DocumentStatus posted);

    /**
     * Số chứng từ khấu trừ còn hiệu lực ở các tháng <b>sau</b> {@code year}/{@code month}. Khấu trừ theo số dư lũy kế nên chứng từ
     * của tháng trước không được tính hay đảo khi tháng sau đã có chứng từ (ADR 0040).
     */
    @Query("""
            select count(r) from VatDeductionRun r
            where r.reversalOfId is null
              and (r.periodYear > :year or (r.periodYear = :year and r.periodMonth > :month))
              and not exists (select 1 from VatDeductionRun x where x.reversalOfId = r.id and x.status = :posted)
            """)
    long countEffectiveAfter(
            @Param("year") int year, @Param("month") int month, @Param("posted") DocumentStatus posted);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(r) from VatDeductionRun r where r.docDate between :from and :to and r.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
