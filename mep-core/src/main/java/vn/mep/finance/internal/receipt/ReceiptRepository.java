package vn.mep.finance.internal.receipt;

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

/** Phiếu thu của tenant hiện tại. Gọi trong transaction của service. */
public interface ReceiptRepository extends JpaRepository<Receipt, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} (như {@code JournalVoucherRepository}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from Receipt r where r.id = :id")
    Optional<Receipt> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): duyệt, trả về và đặt {@code POSTED} xếp hàng ở đây. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Receipt r where r.id = :id")
    Optional<Receipt> findForUpdate(@Param("id") UUID id);

    Optional<Receipt> findByReversalOfId(UUID reversalOfId);

    List<Receipt> findByReversalOfIdIn(Collection<UUID> originals);

    Page<Receipt> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<Receipt> findByDocDateBetweenAndStatus(LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /** Quỹ còn phiếu chưa ghi sổ (nháp, chờ duyệt, đã duyệt chưa hạch toán). */
    boolean existsByCashAccountIdAndStatusNot(UUID cashAccountId, DocumentStatus status);
}
