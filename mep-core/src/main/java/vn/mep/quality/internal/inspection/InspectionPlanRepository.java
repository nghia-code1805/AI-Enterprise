package vn.mep.quality.internal.inspection;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Tiêu chuẩn kiểm tra của tenant hiện tại. Gọi trong transaction của service. */
interface InspectionPlanRepository extends JpaRepository<InspectionPlan, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa chỉ tiêu phải đổi {@code ETag} của tiêu chuẩn). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select p from InspectionPlan p where p.id = :id")
    Optional<InspectionPlan> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from InspectionPlan p where p.id = :id")
    Optional<InspectionPlan> findForUpdate(@Param("id") UUID id);

    @Query("select coalesce(max(p.versionNo), 0) from InspectionPlan p where p.itemId = :itemId and p.stage = :stage")
    int lastVersionNo(@Param("itemId") UUID itemId, @Param("stage") InspectionStage stage);

    Optional<InspectionPlan> findByItemIdAndStageAndStatus(UUID itemId, InspectionStage stage, PlanStatus status);

    @Query(
            "select p.itemId from InspectionPlan p where p.stage = :stage and p.status = :status and p.itemId in :itemIds")
    List<UUID> itemsWith(
            @Param("stage") InspectionStage stage,
            @Param("status") PlanStatus status,
            @Param("itemIds") Collection<UUID> itemIds);

    @Query("""
            select p from InspectionPlan p
            where (:itemId is null or p.itemId = :itemId) and (:stage is null or p.stage = :stage)
                and (:status is null or p.status = :status)
            """)
    Page<InspectionPlan> search(
            @Param("itemId") @Nullable UUID itemId,
            @Param("stage") @Nullable InspectionStage stage,
            @Param("status") @Nullable PlanStatus status,
            Pageable pageable);
}
