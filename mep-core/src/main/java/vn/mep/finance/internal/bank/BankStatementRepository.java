package vn.mep.finance.internal.bank;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** Sao kê của tenant hiện tại. Gọi trong transaction của service. */
public interface BankStatementRepository
        extends JpaRepository<BankStatement, UUID>, JpaSpecificationExecutor<BankStatement> {

    boolean existsByCashAccountIdAndStatementNoIgnoreCase(UUID cashAccountId, String statementNo);

    boolean existsByCashAccountIdAndFileSha256(UUID cashAccountId, String fileSha256);
}
