package vn.mep.finance.internal.transfer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Mẫu tệp chuyển tiền của tenant hiện tại. Gọi trong transaction của service. */
public interface TransferLayoutRepository extends JpaRepository<TransferLayout, UUID> {

    Optional<TransferLayout> findByCashAccountId(UUID cashAccountId);
}
