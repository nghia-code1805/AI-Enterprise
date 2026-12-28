package vn.mep.platform.internal.importing;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Lô nhập của tenant hiện tại (RLS lọc theo tenant). */
interface ImportBatchRepository extends JpaRepository<ImportBatch, UUID>, JpaSpecificationExecutor<ImportBatch> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ImportBatch b where b.id = :id")
    Optional<ImportBatch> findForUpdate(UUID id);

    long countByStatus(ImportBatchStatus status);

    Optional<ImportBatch> findFirstByKindAndContentHashAndStatusIn(
            String kind, String contentHash, Collection<ImportBatchStatus> statuses);
}
