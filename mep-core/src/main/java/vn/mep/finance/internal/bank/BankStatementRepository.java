package vn.mep.finance.internal.bank;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Sao kê của tenant hiện tại. Gọi trong transaction của service. */
public interface BankStatementRepository extends JpaRepository<BankStatement, UUID> {

    boolean existsByCashAccountIdAndStatementNoIgnoreCase(UUID cashAccountId, String statementNo);

    boolean existsByCashAccountIdAndFileSha256(UUID cashAccountId, String fileSha256);

    Page<BankStatement> findByCashAccountId(UUID cashAccountId, Pageable pageable);
}
