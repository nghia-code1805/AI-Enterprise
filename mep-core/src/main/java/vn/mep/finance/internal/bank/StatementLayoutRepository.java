package vn.mep.finance.internal.bank;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Mẫu tệp sao kê của tenant hiện tại. Gọi trong transaction của service. */
public interface StatementLayoutRepository extends JpaRepository<StatementLayout, UUID> {

    Optional<StatementLayout> findByCashAccountId(UUID cashAccountId);
}
