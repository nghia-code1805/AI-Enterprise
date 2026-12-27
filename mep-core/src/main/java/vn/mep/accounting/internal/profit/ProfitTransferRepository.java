package vn.mep.accounting.internal.profit;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Chứng từ chuyển lợi nhuận của tenant hiện tại. Gọi trong transaction của service. */
interface ProfitTransferRepository extends JpaRepository<ProfitTransfer, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT}. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select t from ProfitTransfer t where t.id = :id")
    Optional<ProfitTransfer> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ProfitTransfer t where t.id = :id")
    Optional<ProfitTransfer> findForUpdate(@Param("id") UUID id);

    Optional<ProfitTransfer> findByReversalOfId(UUID reversalOfId);

    Page<ProfitTransfer> findByFiscalYear(int fiscalYear, Pageable pageable);

    Page<ProfitTransfer> findByFiscalYearAndStatus(int fiscalYear, DocumentStatus status, Pageable pageable);

    /** Số chứng từ của năm chưa ghi sổ, kể cả phiếu đảo. */
    long countByFiscalYearAndStatusNot(int fiscalYear, DocumentStatus status);
}
