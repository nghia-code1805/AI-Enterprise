package vn.mep.accounting.internal.voucher;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Phiếu kế toán của tenant hiện tại. Gọi trong transaction của service. */
public interface JournalVoucherRepository
        extends JpaRepository<JournalVoucher, UUID>, JpaSpecificationExecutor<JournalVoucher> {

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

    List<JournalVoucher> findByReversalOfIdIn(Collection<UUID> originals);

    /** Số phiếu chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(v) from JournalVoucher v where v.docDate between :from and :to and v.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);

    /** Tổng Nợ của các phiếu, cho danh sách; phiếu chưa có dòng thì không có mặt. */
    @Query("""
            select l.journalVoucher.id as voucherId, sum(l.debit) as totalDebit from JournalVoucherLine l
            where l.journalVoucher.id in :ids group by l.journalVoucher.id
            """)
    List<VoucherTotal> totalsOf(@Param("ids") Collection<UUID> ids);

    /** Tổng Nợ của một phiếu. */
    interface VoucherTotal {

        UUID getVoucherId();

        BigDecimal getTotalDebit();
    }
}
