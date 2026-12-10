package vn.mep.masterdata.internal.partner;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;

/**
 * Khách hàng (ADR 0028): tạo ở {@code DRAFT}, người khác duyệt thì {@code ACTIVE}; quyền {@code masterdata.customer:*} kiểm ở
 * đây. Khách hàng còn công nợ mở hay đơn đang xử lý khi ngừng dùng: kiểm ở GĐ 2, khi bán hàng có dữ liệu.
 */
@Service
public class CustomerService {

    private static final String LOCK = "md.customer";

    private final CustomerRepository customers;
    private final MasterDataLocks locks;
    private final Clock clock;
    private final PlatformApi platform;

    CustomerService(CustomerRepository customers, MasterDataLocks locks, Clock clock, PlatformApi platform) {
        this.customers = customers;
        this.locks = locks;
        this.clock = clock;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.customer:read')")
    @Transactional(readOnly = true)
    public Page<Customer> page(@Nullable PartnerStatus status, Pageable pageable) {
        return status == null ? customers.findAll(pageable) : customers.findByStatus(status, pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.customer:read')")
    @Transactional(readOnly = true)
    public Customer get(UUID id) {
        return customers.findById(id).orElseThrow(() -> MasterDataNotFound.of("khách hàng", id));
    }

    @PreAuthorize("hasAuthority('masterdata.customer:create')")
    @Transactional
    public Customer create(
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            BigDecimal creditLimit) {
        PartnerFields.requirePaymentTermDays(paymentTermDays);
        locks.lock(LOCK);
        if (customers.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(MasterDataErrorCode.CODE_TAKEN, "Mã khách hàng \"" + code + "\" đã được dùng");
        }
        if (taxCode != null && customers.existsByTaxCode(taxCode)) {
            throw taxCodeTaken(taxCode);
        }
        return save(new Customer(code, name, taxCode, address, paymentTermDays, Amounts.vnd(creditLimit)));
    }

    @PreAuthorize("hasAuthority('masterdata.customer:update')")
    @Transactional
    public Customer update(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            BigDecimal creditLimit) {
        PartnerFields.requirePaymentTermDays(paymentTermDays);
        locks.lock(LOCK);
        Customer customer = load(id, expectedVersion);
        if (taxCode != null && customers.existsByTaxCodeAndIdNot(taxCode, id)) {
            throw taxCodeTaken(taxCode);
        }
        customer.update(
                CurrentUser.require().userId(), name, taxCode, address, paymentTermDays, Amounts.vnd(creditLimit));
        return save(customer);
    }

    /** Duyệt khách hàng {@code DRAFT}: người duyệt khác người tạo và người sửa cuối (kiểm ở {@link Partner#approve}). */
    @PreAuthorize("hasAuthority('masterdata.customer:approve')")
    @Transactional
    public Customer approve(UUID id, long expectedVersion) {
        Customer customer = load(id, expectedVersion);
        customer.approve(CurrentUser.require().userId(), clock.instant());
        return save(customer);
    }

    @PreAuthorize("hasAuthority('masterdata.customer:update')")
    @Transactional
    public Customer deactivate(UUID id, long expectedVersion) {
        Customer customer = load(id, expectedVersion);
        customer.deactivate();
        return save(customer);
    }

    @PreAuthorize("hasAuthority('masterdata.customer:update')")
    @Transactional
    public Customer reactivate(UUID id, long expectedVersion) {
        Customer customer = load(id, expectedVersion);
        customer.reactivate();
        return save(customer);
    }

    /** Ghi rồi báo giao diện (change feed, ADR 0017) trong cùng transaction: hàng chờ duyệt cập nhật qua polling. */
    private Customer save(Customer customer) {
        Customer saved = customers.saveAndFlush(customer);
        platform.notifyChange("md.customer", saved.requireId());
        return saved;
    }

    /** Nạp có khóa dòng rồi kiểm phiên bản: hai người duyệt hay sửa cùng lúc xếp hàng, người sau nhận 409. */
    private Customer load(UUID id, long expectedVersion) {
        Customer customer = customers.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("khách hàng", id));
        ETags.requireVersion(customer, expectedVersion);
        return customer;
    }

    private static BusinessException taxCodeTaken(String taxCode) {
        return new BusinessException(
                MasterDataErrorCode.TAX_CODE_TAKEN, "Mã số thuế " + taxCode + " đã có ở một khách hàng khác");
    }
}
