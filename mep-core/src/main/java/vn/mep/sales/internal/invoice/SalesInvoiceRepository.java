package vn.mep.sales.internal.invoice;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Hóa đơn bán của tenant hiện tại. Gọi trong transaction của service. */
interface SalesInvoiceRepository extends JpaRepository<SalesInvoice, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của hóa đơn). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select i from SalesInvoice i where i.id = :id")
    Optional<SalesInvoice> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from SalesInvoice i where i.id = :id")
    Optional<SalesInvoice> findForUpdate(@Param("id") UUID id);

    /** Hóa đơn thay thế chưa hủy của {@code id}, kể cả bản nháp; database bảo đảm tối đa một. */
    @Query("select i from SalesInvoice i where i.replacesId = :id and i.cancelledAt is null")
    Optional<SalesInvoice> findReplacementOf(@Param("id") UUID id);

    @Query("select i from SalesInvoice i where i.docDate between :from and :to"
            + " and (:status is null or i.status = :status)"
            + " and (:einvoiceStatus is null or i.einvoiceStatus = :einvoiceStatus)")
    Page<SalesInvoice> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("status") @Nullable DocumentStatus status,
            @Param("einvoiceStatus") @Nullable EInvoiceStatus einvoiceStatus,
            Pageable pageable);
}
