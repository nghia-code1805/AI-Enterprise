package vn.mep.finance.internal.bank;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Yêu cầu lấy sao kê của tenant hiện tại. Gọi trong transaction của service. */
public interface BankStatementRequestRepository extends JpaRepository<BankStatementRequest, UUID> {

    Page<BankStatementRequest> findByCashAccountId(UUID cashAccountId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from BankStatementRequest r where r.id = :id")
    Optional<BankStatementRequest> findForUpdate(UUID id);
}
