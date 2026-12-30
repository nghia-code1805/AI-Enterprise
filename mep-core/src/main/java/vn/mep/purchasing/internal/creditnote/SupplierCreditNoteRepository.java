package vn.mep.purchasing.internal.creditnote;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Chứng từ giảm công nợ của tenant hiện tại. Gọi trong transaction của service. */
public interface SupplierCreditNoteRepository
        extends JpaRepository<SupplierCreditNote, UUID>, JpaSpecificationExecutor<SupplierCreditNote> {

    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select n from SupplierCreditNote n where n.id = :id")
    Optional<SupplierCreditNote> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from SupplierCreditNote n where n.id = :id")
    Optional<SupplierCreditNote> findForUpdate(@Param("id") UUID id);

    Optional<SupplierCreditNote> findByReversalOfId(UUID reversalOfId);

    List<SupplierCreditNote> findByReversalOfIdIn(Collection<UUID> originals);
}
