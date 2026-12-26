package vn.mep.masterdata.internal.bank;

import java.time.Clock;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.partner.Customer;
import vn.mep.masterdata.internal.partner.CustomerRepository;
import vn.mep.masterdata.internal.partner.PartnerStatus;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;

/**
 * Tài khoản ngân hàng của khách hàng (ADR 0036): xem ({@code masterdata.customer-bank-account:read}), thêm, sửa, ngừng dùng và
 * dùng lại ({@code :update}, bắt buộc đăng nhập hai lớp). Từ ADR 0069 đây cũng là nơi nhận tiền trả lại khách, nên giữ lúc đổi để áp quy tắc 7
 * ngày (mục 10.3) như tài khoản nhà cung cấp.
 */
@Service
public class CustomerBankAccountService {

    static final String TOPIC = "md.customer_bank_account";
    private static final String LOCK = "md.customer_bank_account";

    private final CustomerBankAccountRepository accounts;
    private final CustomerRepository customers;
    private final MasterDataLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    CustomerBankAccountService(
            CustomerBankAccountRepository accounts,
            CustomerRepository customers,
            MasterDataLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.accounts = accounts;
        this.customers = customers;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('masterdata.customer-bank-account:read')")
    @Transactional(readOnly = true)
    public Page<CustomerBankAccount> page(UUID customerId, Pageable pageable) {
        if (!customers.existsById(customerId)) {
            throw MasterDataNotFound.of("khách hàng", customerId);
        }
        return accounts.findByCustomerId(customerId, pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.customer-bank-account:read')")
    @Transactional(readOnly = true)
    public CustomerBankAccount get(UUID customerId, UUID id) {
        return owned(customerId, id);
    }

    @PreAuthorize("hasAuthority('masterdata.customer-bank-account:update')")
    @Transactional
    public CustomerBankAccount create(UUID customerId, String bankName, String accountNo, String accountHolder) {
        locks.lock(LOCK);
        requireCustomerOpen(customerId);
        String number = accountNo.strip();
        if (accounts.existsByCustomerIdAndAccountNoIgnoreCaseAndStatus(customerId, number, MasterStatus.ACTIVE)) {
            throw taken();
        }
        CustomerBankAccount saved = accounts.saveAndFlush(
                new CustomerBankAccount(customerId, bankName.strip(), number, accountHolder.strip(), clock.instant()));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('masterdata.customer-bank-account:update')")
    @Transactional
    public CustomerBankAccount update(
            UUID customerId,
            UUID id,
            long expectedVersion,
            String bankName,
            String accountNo,
            String accountHolder,
            MasterStatus status) {
        locks.lock(LOCK);
        CustomerBankAccount account = owned(customerId, id);
        ETags.requireVersion(account, expectedVersion);
        String number = accountNo.strip();
        if (status == MasterStatus.ACTIVE) {
            requireCustomerOpen(customerId);
            if (accounts.existsByCustomerIdAndAccountNoIgnoreCaseAndStatusAndIdNot(
                    customerId, number, MasterStatus.ACTIVE, id)) {
                throw taken();
            }
        }
        account.changeDetails(bankName.strip(), number, accountHolder.strip(), clock.instant());
        account.changeStatus(status);
        CustomerBankAccount saved = accounts.saveAndFlush(account);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    private CustomerBankAccount owned(UUID customerId, UUID id) {
        CustomerBankAccount account =
                accounts.findById(id).orElseThrow(() -> MasterDataNotFound.of("tài khoản ngân hàng khách hàng", id));
        if (!account.getCustomerId().equals(customerId)) {
            throw MasterDataNotFound.of("tài khoản ngân hàng khách hàng", id);
        }
        return account;
    }

    private void requireCustomerOpen(UUID customerId) {
        Customer customer =
                customers.findForShare(customerId).orElseThrow(() -> MasterDataNotFound.of("khách hàng", customerId));
        if (customer.getStatus() == PartnerStatus.INACTIVE || customer.getStatus() == PartnerStatus.CANCELLED) {
            throw new BusinessException(MasterDataErrorCode.REFERENCE_INACTIVE, "Khách hàng đã ngừng dùng hoặc đã hủy");
        }
    }

    private static BusinessException taken() {
        return new BusinessException(
                MasterDataErrorCode.CODE_TAKEN, "Khách hàng đã có tài khoản đang dùng với số tài khoản này");
    }
}
