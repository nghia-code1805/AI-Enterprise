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

/** Phiếu kiểm tra của tenant hiện tại. Gọi trong transaction của service. */
interface InspectionRepository extends JpaRepository<Inspection, UUID> {

    /** Nạp và tăng phiên bản ngay (ghi kết quả chỉ tiêu phải đổi {@code ETag} của phiếu). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select i from Inspection i where i.id = :id")
    Optional<Inspection> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Inspection i where i.id = :id")
    Optional<Inspection> findForUpdate(@Param("id") UUID id);

    boolean existsByStockMoveLineIdAndStatus(UUID stockMoveLineId, InspectionStatus status);

    /** Theo thứ tự kết luận: phần tử sau cùng của mỗi dòng là lần có hiệu lực. */
    List<Inspection> findByStockMoveLineIdInAndStatusOrderByConcludedAtAscIdAsc(
            Collection<UUID> stockMoveLineIds, InspectionStatus status);

    @Query("""
            select i from Inspection i
            where (:stage is null or i.stage = :stage) and (:status is null or i.status = :status)
                and (:stockMoveId is null or i.stockMoveId = :stockMoveId)
                and (:productionOrderId is null or i.productionOrderId = :productionOrderId)
            """)
    Page<Inspection> search(
            @Param("stage") @Nullable InspectionStage stage,
            @Param("status") @Nullable InspectionStatus status,
            @Param("stockMoveId") @Nullable UUID stockMoveId,
            @Param("productionOrderId") @Nullable UUID productionOrderId,
            Pageable pageable);
}
