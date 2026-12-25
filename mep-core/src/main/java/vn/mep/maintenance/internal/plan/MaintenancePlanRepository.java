package vn.mep.maintenance.internal.plan;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.maintenance.internal.UsageStatus;

/** Kế hoạch bảo trì của tenant hiện tại. Gọi trong transaction của service. */
public interface MaintenancePlanRepository extends JpaRepository<MaintenancePlan, UUID> {

    @Query("select p from MaintenancePlan p where (:equipmentId is null or p.equipmentId = :equipmentId)"
            + " and (:status is null or p.status = :status)")
    Page<MaintenancePlan> page(
            @Param("equipmentId") @Nullable UUID equipmentId,
            @Param("status") @Nullable UsageStatus status,
            Pageable pageable);

    @Query("select p from MaintenancePlan p where lower(p.code) = lower(:code)")
    Optional<MaintenancePlan> ofCode(@Param("code") String code);

    @Query("select p from MaintenancePlan p where p.equipmentId = :equipmentId and p.status = 'ACTIVE' order by p.code")
    List<MaintenancePlan> activeOf(@Param("equipmentId") UUID equipmentId);

    @Query("select o.id from MaintenanceOrder o where o.maintenancePlanId = :planId and o.status = 'OPEN'")
    Optional<UUID> openOrderOf(@Param("planId") UUID planId);
}
