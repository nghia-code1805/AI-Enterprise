package vn.mep.finance.internal.transfer;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Lệnh chuyển tiền của tenant hiện tại. Gọi trong transaction của service. */
public interface TransferOrderRepository
        extends JpaRepository<TransferOrder, UUID>, JpaSpecificationExecutor<TransferOrder> {

    /** Nạp để đổi lệnh hoặc dòng của nó: khóa này đã tăng {@code version} một lần nên {@code ETag} đổi cả khi chỉ dòng đổi. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select o from TransferOrder o where o.id = :id")
    Optional<TransferOrder> findForChange(@Param("id") UUID id);

    /** Số lớn nhất đã cấp trong năm; gọi dưới khóa vì hai lệnh lập cùng lúc sẽ thấy cùng một số. */
    @Query("select max(o.code) from TransferOrder o where o.code like concat(:prefix, '%')")
    @Nullable
    String lastCode(@Param("prefix") String prefix);
}
