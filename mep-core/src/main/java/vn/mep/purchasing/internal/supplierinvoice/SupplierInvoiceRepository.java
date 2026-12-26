package vn.mep.purchasing.internal.supplierinvoice;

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

/** Hóa đơn mua vào của tenant hiện tại. Gọi trong transaction của service. */
public interface SupplierInvoiceRepository extends JpaRepository<SupplierInvoice, UUID> {

    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select i from SupplierInvoice i where i.id = :id")
    Optional<SupplierInvoice> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from SupplierInvoice i where i.id = :id")
    Optional<SupplierInvoice> findForUpdate(@Param("id") UUID id);

    Optional<SupplierInvoice> findByReversalOfId(UUID reversalOfId);

    List<SupplierInvoice> findByReversalOfIdIn(Collection<UUID> originals);

    Page<SupplierInvoice> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<SupplierInvoice> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);
}
