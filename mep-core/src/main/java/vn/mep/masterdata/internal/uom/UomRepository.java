package vn.mep.masterdata.internal.uom;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Đơn vị tính của tenant hiện tại. Gọi trong transaction của service. */
public interface UomRepository extends JpaRepository<Uom, UUID>, JpaSpecificationExecutor<Uom> {

    boolean existsByCodeIgnoreCase(String code);

    Optional<Uom> findByCodeIgnoreCase(String code);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE): đơn vị không bị ngừng dùng khi mặt hàng hay quy đổi đang chọn nó. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select u from Uom u where u.id = :id")
    Optional<Uom> findForShare(UUID id);

    /** Nạp và khóa dòng (FOR UPDATE) để việc ngừng dùng xếp hàng với việc chọn đơn vị. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Uom u where u.id = :id")
    Optional<Uom> findForUpdate(UUID id);
}
