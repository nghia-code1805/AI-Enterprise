package vn.mep.maintenance.internal.order;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Phụ tùng của phiếu bảo trì, tenant hiện tại. Gọi trong transaction của service. */
interface OrderPartRepository extends JpaRepository<OrderPart, UUID> {

    /** Mọi dòng, kể cả dòng đã bỏ. */
    @Query("select p from OrderPart p where p.maintenanceOrderId = :orderId order by p.lineNo")
    List<OrderPart> allOf(@Param("orderId") UUID orderId);

    /** Danh sách đang dùng. */
    @Query("select p from OrderPart p where p.maintenanceOrderId = :orderId and p.quantity > 0 order by p.lineNo")
    List<OrderPart> of(@Param("orderId") UUID orderId);
}
