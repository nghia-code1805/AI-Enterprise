package vn.mep.sales.internal.delivery;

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

/** Dòng giao hàng của tenant hiện tại. */
@Transactional(readOnly = true)
public interface DeliveryLineRepository extends JpaRepository<DeliveryLine, UUID> {

    /** Khóa các dòng của một phiếu xuất ({@code FOR UPDATE}). Người gọi đã khóa đơn bán trước. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DeliveryLine d where d.stockMoveId = :stockMoveId order by d.id")
    @Transactional
    List<DeliveryLine> lockByStockMove(@Param("stockMoveId") UUID stockMoveId);

    /** Id các đơn bán của những dòng này; không nạp dòng vào persistence context. */
    @Query("select distinct d.salesOrderId from DeliveryLine d where d.id in :ids")
    List<UUID> salesOrderIdsOf(@Param("ids") Collection<UUID> ids);

    /** Khóa các dòng theo id ({@code FOR UPDATE}). Người gọi đã khóa các đơn bán trước. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DeliveryLine d where d.id in :ids order by d.id")
    @Transactional
    List<DeliveryLine> lockAll(@Param("ids") Collection<UUID> ids);

    /** Dòng giao hàng của khách hàng còn chưa lập hóa đơn hết. */
    @Query("select d from DeliveryLine d where d.reversed = false and d.invoicedQuantity < d.baseQuantity"
            + " and exists (select 1 from SalesOrder o where o.id = d.salesOrderId and o.customerId = :customerId)")
    Page<DeliveryLine> findOpenByCustomer(@Param("customerId") UUID customerId, Pageable pageable);

    List<DeliveryLine> findBySalesOrderIdOrderByCreatedAt(UUID salesOrderId);
}
