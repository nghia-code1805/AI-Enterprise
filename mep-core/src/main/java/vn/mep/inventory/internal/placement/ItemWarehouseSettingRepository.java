package vn.mep.inventory.internal.placement;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Cấu hình mặt hàng theo kho của tenant hiện tại. Gọi trong transaction của service. */
interface ItemWarehouseSettingRepository extends JpaRepository<ItemWarehouseSetting, UUID> {

    Optional<ItemWarehouseSetting> findByItemIdAndWarehouseId(UUID itemId, UUID warehouseId);

    List<ItemWarehouseSetting> findByWarehouseIdAndFixedLocationIdIsNotNull(UUID warehouseId);

    @Query("""
            select s from ItemWarehouseSetting s
            where (:warehouseId is null or s.warehouseId = :warehouseId) and (:itemId is null or s.itemId = :itemId)
              and (:everyItem = true or s.itemId in :matching)
            """)
    Page<ItemWarehouseSetting> page(
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("itemId") @Nullable UUID itemId,
            @Param("everyItem") boolean everyItem,
            @Param("matching") Collection<UUID> matching,
            Pageable pageable);

    /** Các mặt hàng có cấu hình, ở kho {@code warehouseId} hoặc ở mọi kho. */
    @Query("""
            select distinct s.itemId from ItemWarehouseSetting s
            where :warehouseId is null or s.warehouseId = :warehouseId
            """)
    List<UUID> configuredItems(@Param("warehouseId") @Nullable UUID warehouseId);
}
