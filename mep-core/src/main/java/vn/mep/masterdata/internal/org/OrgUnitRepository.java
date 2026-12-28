package vn.mep.masterdata.internal.org;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import vn.mep.masterdata.internal.MasterStatus;

/** Đơn vị tổ chức của tenant hiện tại. Gọi trong transaction của service (phương thức khai báo thêm không tự mở transaction). */
public interface OrgUnitRepository extends JpaRepository<OrgUnit, UUID>, JpaSpecificationExecutor<OrgUnit> {

    boolean existsByCodeIgnoreCase(String code);

    Optional<OrgUnit> findByCodeIgnoreCase(String code);

    /** Nạp và khóa dòng đơn vị (FOR UPDATE) để việc ngừng dùng xếp hàng với việc chọn đơn vị làm chỗ đặt kho (ADR 0028). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OrgUnit o where o.id = :id")
    Optional<OrgUnit> findForUpdate(UUID id);

    boolean existsByParentIdAndStatus(UUID parentId, MasterStatus status);
}
