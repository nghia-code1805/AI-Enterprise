package vn.mep.maintenance.internal.equipment;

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
import vn.mep.maintenance.internal.UsageStatus;

/** Thiết bị của tenant hiện tại. Gọi trong transaction của service. */
public interface EquipmentRepository extends JpaRepository<Equipment, UUID> {

    @Query(
            "select e from Equipment e where (:orgUnitId is null or e.orgUnitId = :orgUnitId)"
                    + " and (:workCenterId is null or e.workCenterId = :workCenterId) and (:status is null or e.status = :status)")
    Page<Equipment> page(
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("workCenterId") @Nullable UUID workCenterId,
            @Param("status") @Nullable UsageStatus status,
            Pageable pageable);

    @Query(
            "select e from Equipment e where e.status = 'ACTIVE' and e.fixedAssetId in :assets"
                    + " and (:orgUnitId is null or e.orgUnitId = :orgUnitId) and (:workCenterId is null or e.workCenterId = :workCenterId)")
    Page<Equipment> pageInUseOfAssets(
            @Param("assets") Collection<UUID> assets,
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("workCenterId") @Nullable UUID workCenterId,
            Pageable pageable);

    /** Thẻ tài sản của mọi thiết bị đang dùng. */
    @Query("select distinct e.fixedAssetId from Equipment e where e.status = 'ACTIVE' and e.fixedAssetId is not null")
    List<UUID> assetsInUse();

    @Query("select e from Equipment e where lower(e.code) = lower(:code)")
    Optional<Equipment> ofCode(@Param("code") String code);

    /** Số thiết bị đang dùng của trung tâm công việc, không kể {@code exceptId}. */
    @Query(
            "select count(e) from Equipment e where e.workCenterId = :workCenterId and e.status = 'ACTIVE' and e.id <> :exceptId")
    long othersActiveAt(@Param("workCenterId") UUID workCenterId, @Param("exceptId") UUID exceptId);

    /** Có kế hoạch đang dùng tính giờ theo phiếu báo của trung tâm này. */
    @Query(
            "select count(p) > 0 from MaintenancePlan p join Equipment e on e.id = p.equipmentId"
                    + " where e.workCenterId = :workCenterId and e.status = 'ACTIVE' and p.status = 'ACTIVE' and p.hourSource = 'WORK_CENTER'")
    boolean hoursCountedAt(@Param("workCenterId") UUID workCenterId);

    /** Thiết bị này có kế hoạch đang dùng tính giờ theo phiếu báo của trung tâm nó đứng. */
    @Query("select count(p) > 0 from MaintenancePlan p"
            + " where p.equipmentId = :id and p.status = 'ACTIVE' and p.hourSource = 'WORK_CENTER'")
    boolean hasWorkCenterPlan(@Param("id") UUID id);

    @Query("select count(o) > 0 from MaintenanceOrder o where o.equipmentId = :id and o.status = 'OPEN'")
    boolean hasOpenOrder(@Param("id") UUID id);

    @Query(
            "select count(d) > 0 from Downtime d where d.equipmentId = :id and d.endedAt is null and d.cancelledAt is null")
    boolean isDown(@Param("id") UUID id);
}
