package vn.mep.purchasing.internal.creditnote;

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

/** Chứng từ giảm công nợ của tenant hiện tại. Gọi trong transaction của service. */
public interface SupplierCreditNoteRepository extends JpaRepository<SupplierCreditNote, UUID> {

    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select n from SupplierCreditNote n where n.id = :id")
    Optional<SupplierCreditNote> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from SupplierCreditNote n where n.id = :id")
    Optional<SupplierCreditNote> findForUpdate(@Param("id") UUID id);

    Optional<SupplierCreditNote> findByReversalOfId(UUID reversalOfId);

    List<SupplierCreditNote> findByReversalOfIdIn(Collection<UUID> originals);

    /** Chứng từ trong khoảng ngày; {@code status}, {@code invoiceId} trống là mọi giá trị. */
    @Query("select n from SupplierCreditNote n where n.docDate between :from and :to"
            + " and (:status is null or n.status = :status)"
            + " and (:invoiceId is null or n.supplierInvoiceId = :invoiceId)")
    Page<SupplierCreditNote> search(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("status") @org.jspecify.annotations.Nullable DocumentStatus status,
            @Param("invoiceId") @org.jspecify.annotations.Nullable UUID invoiceId,
            Pageable pageable);
}
