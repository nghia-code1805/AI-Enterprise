package vn.mep.inventory.internal.stock;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StockBalanceRepository extends JpaRepository<StockBalanceRow, UUID> {

    @Query("""
            select b from StockBalanceRow b
            where (:itemId is null or b.itemId = :itemId)
              and (:warehouseId is null or b.warehouseId = :warehouseId)
              and (:includeEmpty = true or b.quantity > 0)
            """)
    Page<StockBalanceRow> page(
            @Param("itemId") @Nullable UUID itemId,
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("includeEmpty") boolean includeEmpty,
            Pageable pageable);
}
