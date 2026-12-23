package vn.mep.purchasing.internal.order;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Đơn mua của tenant hiện tại. Gọi trong transaction của service. */
public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {

    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select o from PurchaseOrder o where o.id = :id")
    Optional<PurchaseOrder> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): duyệt, đóng, nhận hàng và hóa đơn mua xếp hàng ở đây. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PurchaseOrder o where o.id = :id")
    Optional<PurchaseOrder> findForUpdate(@Param("id") UUID id);

    Page<PurchaseOrder> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<PurchaseOrder> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    boolean existsByRequisitionId(UUID requisitionId);

    /** Đơn mua sinh từ yêu cầu báo giá, nếu có. */
    @Query("select o.id from PurchaseOrder o where o.rfqId = :rfqId")
    Optional<UUID> findIdByRfqId(@Param("rfqId") UUID rfqId);

    /** Đơn đầu kỳ đã nạp từ số đơn này của sổ cũ (kể cả bản nháp), không phân biệt hoa thường. */
    @Query("select count(o) > 0 from PurchaseOrder o where lower(o.openingRef) = lower(:ref)")
    boolean existsByOpeningRef(@Param("ref") String ref);
}
