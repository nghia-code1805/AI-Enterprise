package vn.mep.masterdata.internal.bank;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.mep.masterdata.internal.MasterStatus;

/** Tài khoản ngân hàng khách hàng của tenant hiện tại. Gọi trong transaction của service. */
public interface CustomerBankAccountRepository extends JpaRepository<CustomerBankAccount, UUID> {

    Page<CustomerBankAccount> findByCustomerId(UUID customerId, Pageable pageable);

    boolean existsByCustomerIdAndAccountNoIgnoreCaseAndStatus(UUID customerId, String accountNo, MasterStatus status);

    boolean existsByCustomerIdAndAccountNoIgnoreCaseAndStatusAndIdNot(
            UUID customerId, String accountNo, MasterStatus status, UUID id);
}
