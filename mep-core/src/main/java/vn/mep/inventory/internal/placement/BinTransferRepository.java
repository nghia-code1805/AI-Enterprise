package vn.mep.inventory.internal.placement;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface BinTransferRepository extends JpaRepository<BinTransfer, UUID> {

    List<BinTransfer> findByBatchIdOrderById(UUID batchId);

    @Query("""
            select t from BinTransfer t
            where (:warehouseId is null or t.warehouseId = :warehouseId)
              and (:everywhere = true or t.warehouseId in :warehouses)
              and (:itemId is null or t.itemId = :itemId)
              and (:locationId is null or t.fromLocationId = :locationId or t.toLocationId = :locationId)
            """)
    Page<BinTransfer> page(
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("itemId") @Nullable UUID itemId,
            @Param("locationId") @Nullable UUID locationId,
            @Param("everywhere") boolean everywhere,
            @Param("warehouses") Collection<UUID> warehouses,
            Pageable pageable);
}
