package vn.mep.masterdata.internal.warehouse;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.mep.masterdata.internal.MasterStatus;

/** Vị trí trong kho của tenant hiện tại. Gọi trong transaction của service. */
public interface LocationRepository extends JpaRepository<Location, UUID> {

    boolean existsByWarehouseIdAndCodeIgnoreCase(UUID warehouseId, String code);

    boolean existsByWarehouseIdAndStatus(UUID warehouseId, MasterStatus status);

    boolean existsByParentIdAndStatus(UUID parentId, MasterStatus status);

    Page<Location> findByWarehouseId(UUID warehouseId, Pageable pageable);
}
