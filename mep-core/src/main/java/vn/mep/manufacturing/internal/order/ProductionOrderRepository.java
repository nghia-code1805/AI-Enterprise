package vn.mep.manufacturing.internal.order;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Lệnh sản xuất của tenant hiện tại. Gọi trong transaction của service. */
interface ProductionOrderRepository
        extends JpaRepository<ProductionOrder, UUID>, JpaSpecificationExecutor<ProductionOrder> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của lệnh). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select o from ProductionOrder o where o.id = :id")
    Optional<ProductionOrder> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from ProductionOrder o where o.id = :id")
    Optional<ProductionOrder> findForUpdate(@Param("id") UUID id);

    /** Số lệnh ở sổ cũ đã nạp chưa, không phân biệt hoa thường. */
    @Query("select count(o) > 0 from ProductionOrder o where lower(o.openingRef) = lower(:ref)")
    boolean existsByOpeningRef(@Param("ref") String ref);
}
