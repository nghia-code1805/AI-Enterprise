package vn.mep.masterdata.internal.warehouse;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import vn.mep.masterdata.internal.MasterStatus;

/** Vị trí trong kho của tenant hiện tại. Gọi trong transaction của service. */
public interface LocationRepository extends JpaRepository<Location, UUID>, JpaSpecificationExecutor<Location> {

    boolean existsByWarehouseIdAndCodeIgnoreCase(UUID warehouseId, String code);

    boolean existsByWarehouseIdAndStatus(UUID warehouseId, MasterStatus status);

    boolean existsByParentIdAndStatus(UUID parentId, MasterStatus status);

    Optional<Location> findByWarehouseIdAndCodeIgnoreCase(UUID warehouseId, String code);

    /** Nạp và khóa dòng vị trí (FOR UPDATE): ngừng dùng vị trí xếp hàng với phiếu kho đang chọn nó (khóa chia sẻ). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Location l where l.id = :id")
    Optional<Location> findForUpdate(UUID id);
}
