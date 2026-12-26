package vn.mep.purchasing.internal.receipt;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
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

    /** Dòng nhận hàng của một đơn mua (xem, gợi ý lập hóa đơn). */
    Page<GoodsReceiptLine> findByPurchaseOrderId(UUID purchaseOrderId, Pageable pageable);

    /** Dòng nhận hàng của nhà cung cấp còn chưa lập hóa đơn hết (gợi ý lập hóa đơn). */
    @Query("""
            select r from GoodsReceiptLine r
            where r.reversed = false and r.invoicedQuantity < r.baseQuantity
              and r.purchaseOrderId in (select o.id from PurchaseOrder o where o.supplierId = :supplierId)
            """)
    Page<GoodsReceiptLine> findOpenBySupplier(@Param("supplierId") UUID supplierId, Pageable pageable);

    /** Lần nhận chưa đảo của một đơn mua, cũ trước; để lập phiếu xuất trả. */
    @Query("select r from GoodsReceiptLine r where r.purchaseOrderId = :orderId and r.reversed = false"
            + " order by r.receivedOn, r.id")
    List<GoodsReceiptLine> findActiveByOrder(@Param("orderId") UUID orderId);

    /** Dòng nhận hàng của nhà cung cấp đang ở bước {@code state}, cùng luật với {@link GoodsReceiptLine#state()}. */
    @Query("""
            select r from GoodsReceiptLine r
            where r.reversed = false
              and r.purchaseOrderId in (select o.id from PurchaseOrder o where o.supplierId = :supplierId)
              and :state = case
                when r.creditedQuantity > r.returnedQuantity then 'AWAITING_RETURN'
                when r.baseQuantity - r.returnedQuantity > r.invoicedQuantity - r.creditedQuantity then 'AWAITING_INVOICE'
                when r.baseQuantity - r.returnedQuantity < r.invoicedQuantity - r.creditedQuantity then 'AWAITING_CREDIT_NOTE'
                else 'CLOSED' end
            """)
    Page<GoodsReceiptLine> findBySupplierInState(
            @Param("supplierId") UUID supplierId, @Param("state") String state, Pageable pageable);

    /** Đơn mua của các dòng nhận hàng, không nạp thực thể. */
    @Query("select distinct r.purchaseOrderId from GoodsReceiptLine r where r.id in :ids")
    List<UUID> findOrderIds(@Param("ids") Collection<UUID> ids);
}
