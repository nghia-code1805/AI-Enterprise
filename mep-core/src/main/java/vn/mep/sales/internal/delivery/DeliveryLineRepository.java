package vn.mep.sales.internal.delivery;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Dòng giao hàng của tenant hiện tại. */
@Transactional(readOnly = true)
public interface DeliveryLineRepository extends JpaRepository<DeliveryLine, UUID> {

    /** Khóa các dòng của một phiếu xuất ({@code FOR UPDATE}). Người gọi đã khóa đơn bán trước. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DeliveryLine d where d.stockMoveId = :stockMoveId order by d.id")
    @Transactional
    List<DeliveryLine> lockByStockMove(@Param("stockMoveId") UUID stockMoveId);

    List<DeliveryLine> findBySalesOrderIdOrderByCreatedAt(UUID salesOrderId);
}
