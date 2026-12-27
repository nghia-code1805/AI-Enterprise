package vn.mep.accounting.internal.tax;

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

/** Chứng từ thuế thu nhập doanh nghiệp của tenant hiện tại. Gọi trong transaction của service. */
interface IncomeTaxRunRepository extends JpaRepository<IncomeTaxRun, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT}. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from IncomeTaxRun r where r.id = :id")
    Optional<IncomeTaxRun> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from IncomeTaxRun r where r.id = :id")
    Optional<IncomeTaxRun> findForUpdate(@Param("id") UUID id);

    Optional<IncomeTaxRun> findByReversalOfId(UUID reversalOfId);

    Page<IncomeTaxRun> findByFiscalYear(int fiscalYear, Pageable pageable);

    Page<IncomeTaxRun> findByFiscalYearAndStatus(int fiscalYear, DocumentStatus status, Pageable pageable);

    /** Số chứng từ của năm chưa ghi sổ, kể cả phiếu đảo. */
    long countByFiscalYearAndStatusNot(int fiscalYear, DocumentStatus status);

    long countByDocDateBetweenAndStatusNot(LocalDate from, LocalDate to, DocumentStatus status);

    /**
     * Chứng từ còn hiệu lực (đã ghi sổ, chưa bị đảo) của các năm, theo năm rồi theo thứ tự ghi sổ. Số chứng từ cấp tuần tự lúc duyệt cấp cuối nên thứ tự
     * số là thứ tự ghi sổ trong năm.
     */
    @Query("""
            select r from IncomeTaxRun r
            where r.fiscalYear between :fromYear and :toYear and r.status = vn.mep.platform.kernel.DocumentStatus.POSTED
              and r.reversalOfId is null
              and not exists (select 1 from IncomeTaxRun v where v.reversalOfId = r.id
                              and v.status = vn.mep.platform.kernel.DocumentStatus.POSTED)
            order by r.fiscalYear, r.docNo
            """)
    List<IncomeTaxRun> findEffective(@Param("fromYear") int fromYear, @Param("toYear") int toYear);
}
