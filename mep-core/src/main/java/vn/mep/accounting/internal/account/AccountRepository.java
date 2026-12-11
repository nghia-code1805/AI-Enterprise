package vn.mep.accounting.internal.account;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Tài khoản chi tiết của tenant hiện tại. Gọi trong transaction của service. */
public interface AccountRepository extends JpaRepository<Account, UUID> {

    boolean existsByCodeIgnoreCase(String code);

    /** Có tài khoản chi tiết nào mang số hiệu bắt đầu bằng {@code prefix} (kể cả bằng nó) không. */
    boolean existsByCodeStartingWithIgnoreCase(String prefix);

    Page<Account> findBySystemCode(String systemCode, Pageable pageable);

    long countByParentIdAndStatus(UUID parentId, AccountStatus status);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE): tài khoản cha không bị ngừng dùng khi một tài khoản con đang chọn nó. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findForShare(UUID id);

    /** Nạp và khóa dòng (FOR UPDATE) để việc ngừng dùng xếp hàng với việc thêm tài khoản con. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findForUpdate(UUID id);
}
