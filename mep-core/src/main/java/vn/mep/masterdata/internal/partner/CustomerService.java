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
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterDataUsageGuard;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.TextSearch;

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

    private final MasterDataUsageGuard usage;
    private final CustomerCreditLimitChangeRepository changes;

    CustomerService(
            CustomerRepository customers,
            MasterDataLocks locks,
            Clock clock,
            PlatformApi platform,
            MasterDataUsageGuard usage,
            CustomerCreditLimitChangeRepository changes) {
        this.usage = usage;
        this.changes = changes;
        this.customers = customers;
        this.locks = locks;
        this.clock = clock;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.customer:read')")
    @Transactional(readOnly = true)
    public Page<Customer> page(@Nullable String q, @Nullable PartnerStatus status, Pageable pageable) {
        return TextSearch.of(q).page(customers, TextSearch.equal("status", status), pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.customer:read')")
    @Transactional(readOnly = true)
    public Customer get(UUID id) {
        return customers.findById(id).orElseThrow(() -> MasterDataNotFound.of("khách hàng", id));
    }

    @PreAuthorize("hasAuthority('masterdata.customer:create')")
    @Transactional
    public Customer create(
            String code, String name, @Nullable String taxCode, @Nullable String address, int paymentTermDays) {
        PartnerFields.requirePaymentTermDays(paymentTermDays);
        locks.lock(LOCK);
        if (customers.existsByCodeIgnoreCaseAndStatusNot(code, PartnerStatus.CANCELLED)) {
            throw new BusinessException(MasterDataErrorCode.CODE_TAKEN, "Mã khách hàng \"" + code + "\" đã được dùng");
        }
        if (taxCode != null && customers.existsByTaxCodeAndStatusNot(taxCode, PartnerStatus.CANCELLED)) {
            throw taxCodeTaken(taxCode);
        }
        return save(new Customer(code, name, taxCode, address, paymentTermDays));
    }

    @PreAuthorize("hasAuthority('masterdata.customer:update')")
    @Transactional
    public Customer update(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays) {
        PartnerFields.requirePaymentTermDays(paymentTermDays);
        locks.lock(LOCK);
        Customer customer = load(id, expectedVersion);
        customer.assertEditable(name, taxCode);
        if (taxCode != null && customers.existsByTaxCodeAndIdNotAndStatusNot(taxCode, id, PartnerStatus.CANCELLED)) {
            throw taxCodeTaken(taxCode);
        }
        customer.update(CurrentUser.require().userId(), name, taxCode, address, paymentTermDays);
        return save(customer);
    }

    /** Kết quả đặt hạn mức: {@code change} khác {@code null} khi hạn mức tăng và thành đề nghị chờ duyệt. */
    public record CreditLimitResult(
            Customer customer, @Nullable CustomerCreditLimitChange change) {}

    /**
     * Đặt hạn mức công nợ: quyền riêng, không đi qua {@code update} (ADR 0028). Giảm hoặc giữ thì có hiệu lực ngay; tăng thì tạo
     * đề nghị chờ người khác duyệt, hạn mức chưa đổi, lý do bắt buộc (ADR 0050). Khách hàng khóa dòng {@code FOR UPDATE} trước,
     * nên hai lần đặt đồng thời xếp hàng và chỉ một đề nghị chờ.
     */
    @PreAuthorize("hasAuthority('masterdata.customer-credit-limit:update')")
    @Transactional
    public CreditLimitResult setCreditLimit(
            UUID id, long expectedVersion, BigDecimal creditLimit, @Nullable String reason) {
        Customer customer = load(id, expectedVersion);
        BigDecimal limit = Amounts.vnd(creditLimit);
        if (limit.compareTo(customer.getCreditLimit()) <= 0) {
            customer.changeCreditLimit(limit);
            return new CreditLimitResult(save(customer), null);
        }
        customer.requireCreditLimitSettable();
        String why = CustomerCreditLimitChangeService.requireNote(reason, "reason", "Lý do tăng hạn mức");
        if (changes.existsByCustomerIdAndStatus(id, CreditLimitChangeStatus.PENDING)) {
            throw new BusinessException(
                    MasterDataErrorCode.CREDIT_LIMIT_CHANGE_PENDING,
                    "Khách hàng " + customer.getCode() + " đã có đề nghị tăng hạn mức đang chờ duyệt");
        }
        CustomerCreditLimitChange change =
                changes.saveAndFlush(new CustomerCreditLimitChange(id, customer.getCreditLimit(), limit, why));
        platform.notifyChange(CustomerCreditLimitChangeService.TOPIC, change.requireId());
        return new CreditLimitResult(customer, change);
    }

    /** Duyệt khách hàng {@code DRAFT}: người duyệt khác người tạo và người sửa cuối (kiểm ở {@link Partner#approve}). */
    @PreAuthorize("hasAuthority('masterdata.customer:approve')")
    @Transactional
    public Customer approve(UUID id, long expectedVersion) {
        Customer customer = load(id, expectedVersion);
        customer.approve(CurrentUser.require().userId(), clock.instant());
        return save(customer);
    }

    /** Hủy bản nháp lập sai hoặc không được duyệt: nhả mã và mã số thuế (ADR 0028). */
    @PreAuthorize("hasAuthority('masterdata.customer:cancel')")
    @Transactional
    public Customer cancel(UUID id, long expectedVersion) {
        Customer customer = load(id, expectedVersion);
        customer.cancel();
        return save(customer);
    }

    @PreAuthorize("hasAuthority('masterdata.customer:update')")
    @Transactional
    public Customer deactivate(UUID id, long expectedVersion) {
        Customer customer = load(id, expectedVersion);
        // GĐ 2 (thiết kế mục 2.6): còn đơn chưa đóng, công nợ đang theo dõi ở chứng từ chưa ghi sổ… thì không ngừng
        // dùng.
        usage.requireDeactivatable(
                MasterDataKind.CUSTOMER, customer.requireId(), "khách hàng \"" + customer.getCode() + "\"");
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
