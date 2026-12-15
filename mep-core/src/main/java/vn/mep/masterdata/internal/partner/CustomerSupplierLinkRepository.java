package vn.mep.masterdata.internal.partner;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Liên kết bù trừ của tenant hiện tại. Gọi trong transaction của service. */
public interface CustomerSupplierLinkRepository extends JpaRepository<CustomerSupplierLink, UUID> {

    boolean existsByCustomerIdAndStatusIn(UUID customerId, Collection<LinkStatus> statuses);

    boolean existsBySupplierIdAndStatusIn(UUID supplierId, Collection<LinkStatus> statuses);

    /** Lọc theo trạng thái, khách hàng, nhà cung cấp; tham số {@code null} là không lọc. */
    @Query("""
            select l from CustomerSupplierLink l
            where (:status is null or l.status = :status)
              and (:customerId is null or l.customerId = :customerId)
              and (:supplierId is null or l.supplierId = :supplierId)
            """)
    Page<CustomerSupplierLink> search(
            @Nullable LinkStatus status, @Nullable UUID customerId, @Nullable UUID supplierId, Pageable pageable);

    /** Nạp và khóa dòng (FOR UPDATE): duyệt, hủy, ngừng cùng một liên kết xếp hàng với nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from CustomerSupplierLink l where l.id = :id")
    Optional<CustomerSupplierLink> findForUpdate(UUID id);
}
