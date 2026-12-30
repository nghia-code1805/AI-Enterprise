package vn.mep.inventory.internal.stock;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StockLocationBalanceRepository extends JpaRepository<StockLocationBalanceRow, UUID> {

    @Query("""
            select b.itemId as itemId, count(b.id) as rows from StockLocationBalanceRow b
            where (:itemId is null or b.itemId = :itemId)
              and (:warehouseId is null or b.warehouseId = :warehouseId)
              and (:locationId is null or b.locationId = :locationId)
              and (:lotId is null or b.lotId = :lotId)
              and (:includeEmpty = true or b.quantity > 0)
            group by b.itemId
            """)
    List<StockBalanceRepository.ItemRows> countByItem(
            @Param("itemId") @Nullable UUID itemId,
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("locationId") @Nullable UUID locationId,
            @Param("lotId") @Nullable UUID lotId,
            @Param("includeEmpty") boolean includeEmpty);

    @Query("""
            select b from StockLocationBalanceRow b
            where b.itemId in :items
              and (:warehouseId is null or b.warehouseId = :warehouseId)
              and (:locationId is null or b.locationId = :locationId)
              and (:lotId is null or b.lotId = :lotId)
              and (:includeEmpty = true or b.quantity > 0)
            order by b.id
            """)
    List<StockLocationBalanceRow> rows(
            @Param("items") Collection<UUID> items,
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("locationId") @Nullable UUID locationId,
            @Param("lotId") @Nullable UUID lotId,
            @Param("includeEmpty") boolean includeEmpty);
}
