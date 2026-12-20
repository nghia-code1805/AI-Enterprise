package vn.mep.masterdata.internal.currency;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Ngoại tệ của tenant hiện tại. Gọi trong transaction của service. */
public interface CurrencyRepository extends JpaRepository<Currency, UUID> {

    boolean existsByCode(String code);

    Optional<Currency> findByCode(String code);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE): ngoại tệ không bị ngừng dùng khi tỷ giá đang được thêm cho nó. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select c from Currency c where c.id = :id")
    Optional<Currency> findForShare(UUID id);

    /** Nạp và khóa dòng (FOR UPDATE) để việc ngừng dùng xếp hàng với việc thêm tỷ giá. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Currency c where c.id = :id")
    Optional<Currency> findForUpdate(UUID id);
}
