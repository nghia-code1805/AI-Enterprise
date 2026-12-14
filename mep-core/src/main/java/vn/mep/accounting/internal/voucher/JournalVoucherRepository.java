package vn.mep.accounting.internal.voucher;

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

/** Phiếu kế toán của tenant hiện tại. Gọi trong transaction của service. */
public interface JournalVoucherRepository extends JpaRepository<JournalVoucher, UUID> {

    /**
     * Nạp phiếu để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} khóa dòng gốc và tăng {@code version} ngay lúc nạp,
     * để {@code ETag} đổi khi dòng đổi và hai lần sửa đồng thời xếp hàng (người sau nhận 409) thay vì deadlock (xem
     * {@code DocumentEntity}).
     */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select v from JournalVoucher v where v.id = :id")
    Optional<JournalVoucher> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): đảo phiếu xếp hàng ở đây để hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from JournalVoucher v where v.id = :id")
    Optional<JournalVoucher> findForUpdate(@Param("id") UUID id);

    Optional<JournalVoucher> findByReversalOfId(UUID reversalOfId);

    Page<JournalVoucher> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<JournalVoucher> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /** Số phiếu chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(v) from JournalVoucher v where v.docDate between :from and :to and v.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
