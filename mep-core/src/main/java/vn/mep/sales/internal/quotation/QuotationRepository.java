package vn.mep.sales.internal.quotation;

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

/** Báo giá của tenant hiện tại. Gọi trong transaction của service. */
public interface QuotationRepository extends JpaRepository<Quotation, UUID> {

    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select q from Quotation q where q.id = :id")
    Optional<Quotation> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): lập đơn bán từ báo giá xếp hàng ở đây. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from Quotation q where q.id = :id")
    Optional<Quotation> findForUpdate(@Param("id") UUID id);

    Page<Quotation> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<Quotation> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);
}
