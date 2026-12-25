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
}
