package vn.mep.masterdata.internal.bank;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.mep.masterdata.internal.MasterStatus;

/** Tài khoản ngân hàng nhà cung cấp của tenant hiện tại. Gọi trong transaction của service. */
public interface SupplierBankAccountRepository extends JpaRepository<SupplierBankAccount, UUID> {

    Page<SupplierBankAccount> findBySupplierId(UUID supplierId, Pageable pageable);

    boolean existsBySupplierIdAndAccountNoIgnoreCaseAndStatus(UUID supplierId, String accountNo, MasterStatus status);

    boolean existsBySupplierIdAndAccountNoIgnoreCaseAndStatusAndIdNot(
            UUID supplierId, String accountNo, MasterStatus status, UUID id);
}
