package vn.mep.finance.internal.transfer;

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
import org.springframework.data.repository.query.Param;

/** Lệnh chuyển tiền của tenant hiện tại. Gọi trong transaction của service. */
public interface TransferOrderRepository extends JpaRepository<TransferOrder, UUID> {

    @Query(
            "select o from TransferOrder o where o.kind in :kinds"
                    + " and (:cashAccountId is null or o.cashAccountId = :cashAccountId) and (:status is null or o.status = :status)")
    Page<TransferOrder> page(
            @Param("kinds") Collection<TransferOrder.TransferKind> kinds,
            @Param("cashAccountId") @Nullable UUID cashAccountId,
            @Param("status") TransferOrder.@Nullable TransferStatus status,
            Pageable pageable);

    /** Nạp để đổi lệnh hoặc dòng của nó: khóa này đã tăng {@code version} một lần nên {@code ETag} đổi cả khi chỉ dòng đổi. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select o from TransferOrder o where o.id = :id")
    Optional<TransferOrder> findForChange(@Param("id") UUID id);

    /** Số lớn nhất đã cấp trong năm; gọi dưới khóa vì hai lệnh lập cùng lúc sẽ thấy cùng một số. */
    @Query("select max(o.code) from TransferOrder o where o.code like concat(:prefix, '%')")
    @Nullable
    String lastCode(@Param("prefix") String prefix);
}
