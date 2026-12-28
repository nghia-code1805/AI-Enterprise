package vn.mep.masterdata.internal.warehouse;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Kho của tenant hiện tại. Gọi trong transaction của service. */
public interface WarehouseRepository extends JpaRepository<Warehouse, UUID>, JpaSpecificationExecutor<Warehouse> {

    boolean existsByCodeIgnoreCase(String code);

    Optional<Warehouse> findByCodeIgnoreCase(String code);

    /** Nạp và khóa dòng kho (FOR UPDATE): sửa, ngừng dùng kho xếp hàng với việc đặt vị trí vào kho. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.id = :id")
    Optional<Warehouse> findForUpdate(UUID id);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE) tới hết transaction: kho không bị ngừng dùng khi vị trí đang được đặt vào. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select w from Warehouse w where w.id = :id")
    Optional<Warehouse> findForShare(UUID id);
}
