package vn.mep.sales.internal.quotation;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Báo giá của tenant hiện tại. Gọi trong transaction của service. */
public interface QuotationRepository extends JpaRepository<Quotation, UUID>, JpaSpecificationExecutor<Quotation> {

    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select q from Quotation q where q.id = :id")
    Optional<Quotation> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): lập đơn bán từ báo giá xếp hàng ở đây. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from Quotation q where q.id = :id")
    Optional<Quotation> findForUpdate(@Param("id") UUID id);

    /** Đơn bán lập từ báo giá. */
    interface OrderLink {
        UUID getQuotationId();

        UUID getOrderId();
    }

    @Query("select o.quotationId as quotationId, o.id as orderId from SalesOrder o where o.quotationId in :ids")
    List<OrderLink> findOrders(@Param("ids") Collection<UUID> ids);
}
