package vn.mep.maintenance.internal.order;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dịch vụ thuê ngoài của phiếu bảo trì, tenant hiện tại. Gọi trong transaction của service. */
interface OrderServiceLineRepository extends JpaRepository<OrderServiceLine, UUID> {

    /** Mọi dòng, kể cả dòng đã gỡ, theo thứ tự gắn. */
    @Query("select s from OrderServiceLine s where s.maintenanceOrderId = :orderId order by s.createdAt, s.id")
    List<OrderServiceLine> allOf(@Param("orderId") UUID orderId);

    /** Lần gắn còn hiệu lực của một dòng hóa đơn, ở bất kỳ phiếu nào. */
    @Query("select s from OrderServiceLine s where s.invoiceLineId = :lineId and s.removedAt is null")
    Optional<OrderServiceLine> attached(@Param("lineId") UUID lineId);

    /** Dòng của một hóa đơn đang gắn và mã phiếu bảo trì giữ nó. */
    record AttachedLine(int lineNo, String orderCode) {}

    @Query("""
            select new vn.mep.maintenance.internal.order.OrderServiceLineRepository$AttachedLine(s.invoiceLineNo, o.code)
            from OrderServiceLine s join MaintenanceOrder o on o.id = s.maintenanceOrderId
            where s.invoiceDocNo = :docNo and s.removedAt is null order by s.invoiceLineNo
            """)
    List<AttachedLine> attachedTo(@Param("docNo") String docNo);
}
