package vn.mep.finance.internal.cash;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Quỹ của tenant hiện tại. Gọi trong transaction của service. */
public interface CashAccountRepository extends JpaRepository<CashAccount, UUID> {

    boolean existsByCodeIgnoreCase(String code);

    Page<CashAccount> findByStatus(CashAccountStatus status, Pageable pageable);

    /** Nạp và khóa dòng (FOR UPDATE): sửa, ngừng dùng quỹ xếp hàng với chứng từ đang chọn quỹ. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CashAccount c where c.id = :id")
    Optional<CashAccount> findForUpdate(UUID id);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE) tới hết transaction: quỹ không bị ngừng dùng khi chứng từ đang chọn nó. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select c from CashAccount c where c.id = :id")
    Optional<CashAccount> findForShare(UUID id);
}
