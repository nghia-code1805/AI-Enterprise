package vn.mep.inventory.internal.movement;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StockMoveRepository extends JpaRepository<StockMove, UUID>, JpaSpecificationExecutor<StockMove> {

    /** Nạp để sửa dòng: tăng {@code version} của phiếu ngay (ETag theo gốc; mẫu {@code SampleVoucherService.editLine}). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select m from StockMove m where m.id = :id")
    Optional<StockMove> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from StockMove m where m.id = :id")
    Optional<StockMove> findForUpdate(@Param("id") UUID id);

    Optional<StockMove> findByReversalOfId(UUID reversalOfId);

    /** Khóa của một dòng tồn đầu kỳ: mặt hàng, kho, vị trí, lô. */
    interface OpeningLine {
        UUID getItemId();

        UUID getWarehouseId();

        @Nullable
        UUID getLocationId();

        @Nullable
        UUID getLotId();
    }

    /** Dòng của mọi phiếu tồn đầu kỳ còn hiệu lực (kể cả nháp, trừ phiếu đã bị đảo): chặn nạp trùng (thiết kế GĐ 2 mục 20). */
    @Query("""
            select l.itemId as itemId, m.warehouseId as warehouseId, l.locationId as locationId, l.lotId as lotId
            from StockMoveLine l join l.stockMove m
            where m.moveType = 'OPENING' and m.reversalOfId is null
              and not exists (
                  select r.id from StockMove r
                  where r.reversalOfId = m.id and r.status = vn.mep.platform.kernel.DocumentStatus.POSTED)
            """)
    List<OpeningLine> openingLines();

    @Query("""
            select new vn.mep.inventory.internal.movement.LotDeviation(
                l.id, m.id, m.docNo, m.docDate, m.warehouseId, l.lineNo, l.itemId, l.lotId, lot.lotNo, l.baseQuantity,
                l.lotIssue, l.skippedLotId, skipped.lotNo, m.createdBy)
            from StockMoveLine l join l.stockMove m join Lot lot on lot.id = l.lotId
                left join Lot skipped on skipped.id = l.skippedLotId
            where l.lotIssue is not null and m.docDate between :from and :to
              and (:warehouseId is null or m.warehouseId = :warehouseId)
              and (:everywhere = true or m.orgUnitId in :units or m.relatedOrgUnitId in :units)
              and (:after is null or l.id > :after)
            order by l.id
            """)
    List<LotDeviation> lotDeviations(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("warehouseId") @Nullable UUID warehouseId,
            @Param("everywhere") boolean everywhere,
            @Param("units") Collection<UUID> units,
            @Param("after") @Nullable UUID after,
            Limit limit);

    /** Phiếu đang làm dở (nháp, chờ xác nhận) lập từ các chứng từ nguồn; không gồm phiếu đảo. */
    @Query("""
            select m from StockMove m
            where m.sourceDocId in :sources and m.reversalOfId is null
              and m.status in (vn.mep.platform.kernel.DocumentStatus.DRAFT,
                vn.mep.platform.kernel.DocumentStatus.PENDING_APPROVAL)
            order by m.id
            """)
    List<StockMove> findUnfinished(@Param("sources") Collection<UUID> sources);
}
