package vn.mep.inventory.internal.stock;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StockBalanceRepository extends JpaRepository<StockBalanceRow, UUID> {

    /** Số dòng tồn của một mặt hàng. */
    interface ItemRows {
        UUID getItemId();

        long getRows();
    }

    @Query("""
            select b.itemId as itemId, count(b.id) as rows from StockBalanceRow b
            where (:itemId is null or b.itemId = :itemId)
              and (:warehouseId is null or b.warehouseId = :warehouseId)
              and (:includeEmpty = true or b.quantity > 0)
            group by b.itemId
            """)
    List<ItemRows> countByItem(
            @Param("itemId") @Nullable UUID itemId,
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("includeEmpty") boolean includeEmpty);

    @Query("""
            select b from StockBalanceRow b
            where b.itemId in :items
              and (:warehouseId is null or b.warehouseId = :warehouseId)
              and (:includeEmpty = true or b.quantity > 0)
            order by b.id
            """)
    List<StockBalanceRow> rows(
            @Param("items") Collection<UUID> items,
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("includeEmpty") boolean includeEmpty);
}
