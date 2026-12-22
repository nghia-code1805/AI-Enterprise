package vn.mep.masterdata.internal.partner;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Đề nghị tăng hạn mức của tenant hiện tại (ADR 0050). Gọi trong transaction của service. */
public interface CustomerCreditLimitChangeRepository extends JpaRepository<CustomerCreditLimitChange, UUID> {

    boolean existsByCustomerIdAndStatus(UUID customerId, CreditLimitChangeStatus status);

    /** Lọc theo trạng thái và khách hàng; tham số {@code null} là không lọc. */
    @Query("""
            select c from CustomerCreditLimitChange c
            where (:status is null or c.status = :status)
              and (:customerId is null or c.customerId = :customerId)
            """)
    Page<CustomerCreditLimitChange> search(
            @Nullable CreditLimitChangeStatus status, @Nullable UUID customerId, Pageable pageable);

    /** Khách hàng của đề nghị, không nạp thực thể: service khóa dòng khách hàng trước rồi mới khóa đề nghị. */
    @Query("select c.customerId from CustomerCreditLimitChange c where c.id = :id")
    Optional<UUID> customerIdOf(UUID id);

    /** Nạp và khóa dòng (FOR UPDATE), sau khi đã khóa dòng khách hàng: duyệt, từ chối, hủy cùng đề nghị xếp hàng. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CustomerCreditLimitChange c where c.id = :id")
    Optional<CustomerCreditLimitChange> findForUpdate(UUID id);
}
