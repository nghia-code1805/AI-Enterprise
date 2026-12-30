package vn.mep.sales.internal.invoice;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Hóa đơn bán của tenant hiện tại. Gọi trong transaction của service. */
interface SalesInvoiceRepository extends JpaRepository<SalesInvoice, UUID>, JpaSpecificationExecutor<SalesInvoice> {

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
}
