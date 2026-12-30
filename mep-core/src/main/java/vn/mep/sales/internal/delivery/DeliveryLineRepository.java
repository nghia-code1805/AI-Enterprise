package vn.mep.sales.internal.delivery;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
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

    /** Dòng giao hàng còn chưa lập hóa đơn hết của khách hàng, trong các đơn vị của đơn bán. */
    @Query("""
            select d from DeliveryLine d
            where d.reversed = false and d.invoicedQuantity < d.baseQuantity
              and d.salesOrderId in (select o.id from SalesOrder o
                where o.customerId = :customerId and (:orgUnitId is null or o.orgUnitId = :orgUnitId)
                  and (:everywhere = true or o.orgUnitId in :units))
            """)
    Page<DeliveryLine> findOpenByCustomer(
            @Param("customerId") UUID customerId,
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("everywhere") boolean everywhere,
            @Param("units") Collection<UUID> units,
            Pageable pageable);

    /** Lần giao chưa đảo của một đơn bán. */
    @Query("""
            select d from DeliveryLine d
            where d.reversed = false
              and d.salesOrderId in (select o.id from SalesOrder o
                where o.id = :orderId and (:everywhere = true or o.orgUnitId in :units))
            """)
    Page<DeliveryLine> findByOrder(
            @Param("orderId") UUID orderId,
            @Param("everywhere") boolean everywhere,
            @Param("units") Collection<UUID> units,
            Pageable pageable);

    /** Hàng đã giao chờ hóa đơn của một khách hàng ở một đơn vị. */
    interface AwaitingInvoice {
        UUID getCustomerId();

        UUID getOrgUnitId();

        long getDeliveries();

        long getLines();

        LocalDate getOldest();
    }

    @Query("""
            select o.customerId as customerId, o.orgUnitId as orgUnitId, count(distinct d.stockMoveId) as deliveries,
                count(d.id) as lines, min(d.deliveredOn) as oldest
            from DeliveryLine d join SalesOrder o on o.id = d.salesOrderId
            where d.reversed = false and d.invoicedQuantity < d.baseQuantity
              and (:everywhere = true or o.orgUnitId in :units)
            group by o.customerId, o.orgUnitId
            order by min(d.deliveredOn), o.customerId, o.orgUnitId
            """)
    List<AwaitingInvoice> awaitingInvoices(
            @Param("everywhere") boolean everywhere, @Param("units") Collection<UUID> units, Limit limit);

    /** Đơn bán, phiếu xuất và ngày giao của một dòng; không nạp thực thể (dòng nạp trước khi khóa sẽ cũ). */
    interface Origin {
        UUID getId();

        UUID getSalesOrderId();

        UUID getStockMoveId();

        LocalDate getDeliveredOn();
    }

    @Query(
            "select d.id as id, d.salesOrderId as salesOrderId, d.stockMoveId as stockMoveId, d.deliveredOn as deliveredOn"
                    + " from DeliveryLine d where d.id in :ids")
    List<Origin> origins(@Param("ids") Collection<UUID> ids);

    List<DeliveryLine> findBySalesOrderIdOrderByCreatedAt(UUID salesOrderId);
}
