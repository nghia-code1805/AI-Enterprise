package vn.mep.purchasing.internal.requisition;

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

/** Đề nghị mua của tenant hiện tại. Gọi trong transaction của service. */
public interface RequisitionRepository extends JpaRepository<Requisition, UUID>, JpaSpecificationExecutor<Requisition> {

    /** Nạp để sửa dòng: {@code PESSIMISTIC_FORCE_INCREMENT}. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from Requisition r where r.id = :id")
    Optional<Requisition> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Requisition r where r.id = :id")
    Optional<Requisition> findForUpdate(@Param("id") UUID id);

    /** Đề nghị mua và đơn mua lập từ nó. */
    interface OrderLink {
        UUID getRequisitionId();

        UUID getOrderId();
    }

    @Query(
            "select o.requisitionId as requisitionId, o.id as orderId from PurchaseOrder o where o.requisitionId in :ids")
    List<OrderLink> findOrders(@Param("ids") Collection<UUID> ids);
}
