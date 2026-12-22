package vn.mep.inventory.internal.movement;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

interface StockMoveRepository extends JpaRepository<StockMove, UUID> {

    /** Nạp để sửa dòng: tăng {@code version} của phiếu ngay (ETag theo gốc; mẫu {@code SampleVoucherService.editLine}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select m from StockMove m where m.id = :id")
    Optional<StockMove> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from StockMove m where m.id = :id")
    Optional<StockMove> findForUpdate(@Param("id") UUID id);

    Optional<StockMove> findByReversalOfId(UUID reversalOfId);

    @Query("""
            select m from StockMove m
            where m.docDate between :from and :to
              and (:direction is null or m.directionColumn = :direction)
              and (:status is null or m.status = :status)
              and (:warehouseId is null or m.warehouseId = :warehouseId or m.toWarehouseId = :warehouseId)
            """)
    Page<StockMove> page(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("direction") @Nullable String direction,
            @Param("status") @Nullable DocumentStatus status,
            @Param("warehouseId") @Nullable UUID warehouseId,
            Pageable pageable);
}
