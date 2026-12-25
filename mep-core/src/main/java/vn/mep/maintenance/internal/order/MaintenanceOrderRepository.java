package vn.mep.maintenance.internal.order;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Phiếu bảo trì của tenant hiện tại. Gọi trong transaction của service. */
interface MaintenanceOrderRepository extends JpaRepository<MaintenanceOrder, UUID> {

    /** @param overdueBefore chỉ lấy phiếu còn mở có hạn trước ngày này; trống là không lọc */
    @Query("select o from MaintenanceOrder o where (:equipmentId is null or o.equipmentId = :equipmentId)"
            + " and (:planId is null or o.maintenancePlanId = :planId) and (:kind is null or o.kind = :kind)"
            + " and (:status is null or o.status = :status)"
            + " and (cast(:overdueBefore as LocalDate) is null or (o.status = 'OPEN' and o.dueOn < :overdueBefore))")
    Page<MaintenanceOrder> page(
            @Param("equipmentId") @Nullable UUID equipmentId,
            @Param("planId") @Nullable UUID planId,
            @Param("kind") @Nullable MaintenanceOrderKind kind,
            @Param("status") @Nullable MaintenanceOrderStatus status,
            @Param("overdueBefore") @Nullable LocalDate overdueBefore,
            Pageable pageable);

    @Query("select max(o.code) from MaintenanceOrder o where o.code like concat(:prefix, '%')")
    @Nullable
    String lastCode(@Param("prefix") String prefix);
}
