package vn.mep.accounting.internal.netting;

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

/** Chứng từ bù trừ của tenant hiện tại. Gọi trong transaction của service. */
public interface NettingVoucherRepository extends JpaRepository<NettingVoucher, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT} (như {@code JournalVoucherRepository}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select v from NettingVoucher v where v.id = :id")
    Optional<NettingVoucher> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): đảo xếp hàng ở đây để hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from NettingVoucher v where v.id = :id")
    Optional<NettingVoucher> findForUpdate(@Param("id") UUID id);

    Optional<NettingVoucher> findByReversalOfId(UUID reversalOfId);

    Page<NettingVoucher> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<NettingVoucher> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(v) from NettingVoucher v where v.docDate between :from and :to and v.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
