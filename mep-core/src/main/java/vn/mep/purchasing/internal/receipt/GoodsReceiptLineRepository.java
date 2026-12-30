package vn.mep.purchasing.internal.receipt;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Dòng nhận hàng của tenant hiện tại. */
@Transactional(readOnly = true)
public interface GoodsReceiptLineRepository extends JpaRepository<GoodsReceiptLine, UUID> {

    /** Khóa các dòng ({@code FOR UPDATE}) theo id tăng dần. Người gọi đã khóa đơn mua trước. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from GoodsReceiptLine r where r.id in :ids order by r.id")
    @Transactional
    List<GoodsReceiptLine> lockAll(@Param("ids") Collection<UUID> ids);

    /** Khóa các dòng của một phiếu nhập ({@code FOR UPDATE}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from GoodsReceiptLine r where r.stockMoveId = :stockMoveId order by r.id")
    @Transactional
    List<GoodsReceiptLine> lockByStockMove(@Param("stockMoveId") UUID stockMoveId);

    List<GoodsReceiptLine> findByStockMoveId(UUID stockMoveId);

    /** Dòng nhận hàng còn hiệu lực (chưa đảo) của một đơn mua: thấy được khi đơn vị của kho nhận hoặc của đơn mua nằm trong phạm vi. */
    @Query("""
            select r from GoodsReceiptLine r
            where r.purchaseOrderId = :orderId
              and r.reversed = false
              and (:everywhere = true or r.orgUnitId in :units
                or r.purchaseOrderId in (select o.id from PurchaseOrder o where o.orgUnitId in :units))
            """)
    Page<GoodsReceiptLine> findByOrder(
            @Param("orderId") UUID orderId,
            @Param("everywhere") boolean everywhere,
            @Param("units") Collection<UUID> units,
            Pageable pageable);

    /** Hàng của một nhà cung cấp nhận ở kho của một đơn vị, còn chờ hóa đơn. */
    interface AwaitingInvoice {
        UUID getSupplierId();

        UUID getOrgUnitId();

        long getReceipts();

        long getLines();

        LocalDate getOldest();
    }

    @Query("""
            select o.supplierId as supplierId, r.orgUnitId as orgUnitId, count(distinct r.stockMoveId) as receipts,
                count(r.id) as lines, min(r.receivedOn) as oldest
            from GoodsReceiptLine r join PurchaseOrder o on o.id = r.purchaseOrderId
            where r.reversed = false and r.creditedQuantity <= r.returnedQuantity
              and r.baseQuantity - r.returnedQuantity > r.invoicedQuantity - r.creditedQuantity
              and (:everywhere = true or r.orgUnitId in :units)
            group by o.supplierId, r.orgUnitId
            order by min(r.receivedOn), o.supplierId, r.orgUnitId
            """)
    List<AwaitingInvoice> awaitingInvoices(
            @Param("everywhere") boolean everywhere, @Param("units") Collection<UUID> units, Limit limit);

    /** Dòng nhận hàng của nhà cung cấp còn chưa lập hóa đơn hết (gợi ý lập hóa đơn). */
    @Query("""
            select r from GoodsReceiptLine r
            where r.reversed = false and r.invoicedQuantity < r.baseQuantity
              and r.purchaseOrderId in (select o.id from PurchaseOrder o where o.supplierId = :supplierId)
              and (:everywhere = true or r.orgUnitId in :units)
            """)
    Page<GoodsReceiptLine> findOpenBySupplier(
            @Param("supplierId") UUID supplierId,
            @Param("everywhere") boolean everywhere,
            @Param("units") Collection<UUID> units,
            Pageable pageable);

    /** Lần nhận chưa đảo của một đơn mua, cũ trước; để lập phiếu xuất trả. */
    @Query("select r from GoodsReceiptLine r where r.purchaseOrderId = :orderId and r.reversed = false"
            + " order by r.receivedOn, r.id")
    List<GoodsReceiptLine> findActiveByOrder(@Param("orderId") UUID orderId);

    /** Dòng nhận hàng của nhà cung cấp đang ở bước {@code state}, cùng luật với {@link GoodsReceiptLine#state()}. */
    @Query("""
            select r from GoodsReceiptLine r
            where r.reversed = false
              and r.purchaseOrderId in (select o.id from PurchaseOrder o where o.supplierId = :supplierId)
              and (:everywhere = true or r.orgUnitId in :units)
              and :state = case
                when r.creditedQuantity > r.returnedQuantity then 'AWAITING_RETURN'
                when r.baseQuantity - r.returnedQuantity > r.invoicedQuantity - r.creditedQuantity then 'AWAITING_INVOICE'
                when r.baseQuantity - r.returnedQuantity < r.invoicedQuantity - r.creditedQuantity then 'AWAITING_CREDIT_NOTE'
                else 'CLOSED' end
            """)
    Page<GoodsReceiptLine> findBySupplierInState(
            @Param("supplierId") UUID supplierId,
            @Param("state") String state,
            @Param("everywhere") boolean everywhere,
            @Param("units") Collection<UUID> units,
            Pageable pageable);

    /** Đơn mua của các dòng nhận hàng, không nạp thực thể. */
    @Query("select distinct r.purchaseOrderId from GoodsReceiptLine r where r.id in :ids")
    List<UUID> findOrderIds(@Param("ids") Collection<UUID> ids);
}
