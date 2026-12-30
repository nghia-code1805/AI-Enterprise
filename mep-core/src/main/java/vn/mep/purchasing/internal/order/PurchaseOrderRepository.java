package vn.mep.purchasing.internal.order;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.masterdata.VatCategory;

/** Đơn mua của tenant hiện tại. Gọi trong transaction của service. */
public interface PurchaseOrderRepository
        extends JpaRepository<PurchaseOrder, UUID>, JpaSpecificationExecutor<PurchaseOrder> {

    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select o from PurchaseOrder o where o.id = :id")
    Optional<PurchaseOrder> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): duyệt, đóng, nhận hàng và hóa đơn mua xếp hàng ở đây. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PurchaseOrder o where o.id = :id")
    Optional<PurchaseOrder> findForUpdate(@Param("id") UUID id);

    /** Loại thuế GTGT của một dòng đơn. */
    interface LineTax {
        UUID getLineId();

        VatCategory getVatCategory();
    }

    @Query("select l.id as lineId, l.vatCategory as vatCategory from PurchaseOrderLine l where l.id in :ids")
    List<LineTax> lineTaxes(@Param("ids") Collection<UUID> ids);

    /** Số đã nhận (đạt và không đạt, đơn vị cơ sở) và số dòng còn chưa nhận đủ của một đơn. */
    interface Receiving {
        UUID getOrderId();

        BigDecimal getHandled();

        long getOpenLines();
    }

    @Query("""
            select l.purchaseOrder.id as orderId, sum(l.receivedQuantity + l.rejectedQuantity) as handled,
                sum(case when l.receivedQuantity + l.rejectedQuantity < l.baseQuantity then 1L else 0L end) as openLines
            from PurchaseOrderLine l where l.purchaseOrder.id in :ids group by l.purchaseOrder.id
            """)
    List<Receiving> receiving(@Param("ids") Collection<UUID> ids);

    boolean existsByRequisitionId(UUID requisitionId);

    /** Đơn mua sinh từ yêu cầu báo giá, nếu có. */
    @Query("select o.id from PurchaseOrder o where o.rfqId = :rfqId")
    Optional<UUID> findIdByRfqId(@Param("rfqId") UUID rfqId);

    /** Đơn đầu kỳ đã nạp từ số đơn này của sổ cũ (kể cả bản nháp), không phân biệt hoa thường. */
    @Query("select count(o) > 0 from PurchaseOrder o where lower(o.openingRef) = lower(:ref)")
    boolean existsByOpeningRef(@Param("ref") String ref);
}
