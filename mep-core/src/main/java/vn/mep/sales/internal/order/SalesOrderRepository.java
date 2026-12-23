package vn.mep.sales.internal.order;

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

/** Đơn bán của tenant hiện tại. Gọi trong transaction của service. */
interface SalesOrderRepository extends JpaRepository<SalesOrder, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa dòng phải đổi {@code ETag} của đơn). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select o from SalesOrder o where o.id = :id")
    Optional<SalesOrder> findForLineEdit(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from SalesOrder o where o.id = :id")
    Optional<SalesOrder> findForUpdate(@Param("id") UUID id);

    Page<SalesOrder> findByDocDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<SalesOrder> findByDocDateBetweenAndStatus(
            LocalDate from, LocalDate to, DocumentStatus status, Pageable pageable);

    boolean existsByQuotationId(UUID quotationId);

    /** Đơn đầu kỳ đã nạp từ số đơn này của sổ cũ (kể cả bản nháp), không phân biệt hoa thường. */
    @Query("select count(o) > 0 from SalesOrder o where lower(o.openingRef) = lower(:ref)")
    boolean existsByOpeningRef(@Param("ref") String ref);
}
