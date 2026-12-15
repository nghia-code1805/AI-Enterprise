package vn.mep.masterdata.internal.partner;

import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;

/**
 * Liên kết bù trừ khách hàng – nhà cung cấp (mục 3, ADR 0008, ADR 0028 mục "Cập nhật 2026-12-15"), quyền
 * {@code masterdata.customer-supplier-link:*}. Chỉ nối hai mặt của cùng một công ty: hai bên đang dùng ({@code ACTIVE}) và cùng mã
 * số thuế gốc (10 chữ số đầu; chi nhánh {@code -001} vẫn nối được với trụ sở). Mỗi bên tối đa một liên kết đang chờ duyệt hoặc
 * đang hiệu lực. Người khác người đề nghị duyệt.
 */
@Service
public class CustomerSupplierLinkService {

    /** Trạng thái còn "chiếm chỗ" của một bên: đang chờ duyệt hoặc đang hiệu lực. */
    static final Set<LinkStatus> OPEN = EnumSet.of(LinkStatus.PENDING, LinkStatus.ACTIVE);

    private static final String LOCK = "md.customer_supplier_link";
    private static final String TOPIC = "md.customer_supplier_link";

    private final CustomerSupplierLinkRepository links;
    private final CustomerRepository customers;
    private final SupplierRepository suppliers;
    private final MasterDataLocks locks;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final PlatformApi platform;

    CustomerSupplierLinkService(
            CustomerSupplierLinkRepository links,
            CustomerRepository customers,
            SupplierRepository suppliers,
            MasterDataLocks locks,
            JdbcClient jdbc,
            Clock clock,
            PlatformApi platform) {
        this.links = links;
        this.customers = customers;
        this.suppliers = suppliers;
        this.locks = locks;
        this.jdbc = jdbc;
        this.clock = clock;
        this.platform = platform;
    }

    /** Một cặp khách hàng – nhà cung cấp cùng mã số thuế gốc, cả hai đang dùng và chưa có liên kết mở. */
    public record Suggestion(
            UUID customerId,
            String customerCode,
            String customerName,
            UUID supplierId,
            String supplierCode,
            String supplierName,
            String taxCode) {}

    @PreAuthorize("hasAuthority('masterdata.customer-supplier-link:read')")
    @Transactional(readOnly = true)
    public Page<CustomerSupplierLink> page(
            @Nullable LinkStatus status, @Nullable UUID customerId, @Nullable UUID supplierId, Pageable pageable) {
        return links.search(status, customerId, supplierId, pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.customer-supplier-link:read')")
    @Transactional(readOnly = true)
    public CustomerSupplierLink get(UUID id) {
        return links.findById(id).orElseThrow(() -> MasterDataNotFound.of("liên kết bù trừ", id));
    }

    /**
     * Gợi ý liên kết (mục 3): cặp khách hàng – nhà cung cấp đang dùng, cùng mã số thuế gốc, chưa bên nào có liên kết mở. Sắp
     * theo mã số thuế rồi mã khách hàng, mã nhà cung cấp (cố định, không nhận {@code sort}).
     */
    @PreAuthorize("hasAuthority('masterdata.customer-supplier-link:read')")
    @Transactional(readOnly = true)
    public Page<Suggestion> suggestions(Pageable pageable) {
        String from = """
                 from md.customer c
                 join md.supplier s on split_part(s.tax_code, '-', 1) = split_part(c.tax_code, '-', 1)
                 where c.status = 'ACTIVE' and s.status = 'ACTIVE'
                   and not exists (select 1 from md.customer_supplier_link l
                                   where l.customer_id = c.id and l.status in ('PENDING', 'ACTIVE'))
                   and not exists (select 1 from md.customer_supplier_link l
                                   where l.supplier_id = s.id and l.status in ('PENDING', 'ACTIVE'))
                """;
        long total = jdbc.sql("select count(*)" + from).query(Long.class).single();
        List<Suggestion> rows = jdbc.sql("select c.id as customer_id, c.code as customer_code, c.name as customer_name,"
                        + " s.id as supplier_id, s.code as supplier_code, s.name as supplier_name,"
                        + " split_part(c.tax_code, '-', 1) as tax_code"
                        + from
                        + " order by tax_code, lower(c.code), lower(s.code), c.id, s.id"
                        + " limit :limit offset :offset")
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, n) -> new Suggestion(
                        rs.getObject("customer_id", UUID.class),
                        rs.getString("customer_code"),
                        rs.getString("customer_name"),
                        rs.getObject("supplier_id", UUID.class),
                        rs.getString("supplier_code"),
                        rs.getString("supplier_name"),
                        rs.getString("tax_code")))
                .list();
        return new PageImpl<>(rows, pageable, total);
    }

    /**
     * Đề nghị liên kết. Khóa dòng khách hàng và nhà cung cấp ({@code FOR UPDATE}) để không ai ngừng dùng hay hủy chúng giữa
     * chừng, và khóa advisory của bảng để hai đề nghị cho cùng một bên xếp hàng (người sau nhận {@code LINK_EXISTS} thay vì lỗi
     * chỉ mục duy nhất).
     */
    @PreAuthorize("hasAuthority('masterdata.customer-supplier-link:create')")
    @Transactional
    public CustomerSupplierLink create(
            UUID customerId, UUID supplierId, LocalDate effectiveFrom, @Nullable String note) {
        locks.lock(LOCK);
        String taxCode = requireSameCompany(customerId, supplierId);
        if (links.existsByCustomerIdAndStatusIn(customerId, OPEN)) {
            throw new BusinessException(
                    MasterDataErrorCode.LINK_EXISTS,
                    "Khách hàng này đã có liên kết bù trừ đang chờ duyệt hoặc đang hiệu lực");
        }
        if (links.existsBySupplierIdAndStatusIn(supplierId, OPEN)) {
            throw new BusinessException(
                    MasterDataErrorCode.LINK_EXISTS,
                    "Nhà cung cấp này đã có liên kết bù trừ đang chờ duyệt hoặc đang hiệu lực");
        }
        return save(new CustomerSupplierLink(customerId, supplierId, taxCode, effectiveFrom, note));
    }

    /** Duyệt đề nghị: người duyệt khác người đề nghị; hai bên vẫn phải đang dùng và cùng mã số thuế gốc. */
    @PreAuthorize("hasAuthority('masterdata.customer-supplier-link:approve')")
    @Transactional
    public CustomerSupplierLink approve(UUID id, long expectedVersion) {
        CustomerSupplierLink link = load(id, expectedVersion);
        requireSameCompany(link.getCustomerId(), link.getSupplierId());
        link.approve(CurrentUser.require().userId(), clock.instant());
        return save(link);
    }

    @PreAuthorize("hasAuthority('masterdata.customer-supplier-link:cancel')")
    @Transactional
    public CustomerSupplierLink cancel(UUID id, long expectedVersion) {
        CustomerSupplierLink link = load(id, expectedVersion);
        link.cancel();
        return save(link);
    }

    @PreAuthorize("hasAuthority('masterdata.customer-supplier-link:update')")
    @Transactional
    public CustomerSupplierLink deactivate(UUID id, long expectedVersion) {
        CustomerSupplierLink link = load(id, expectedVersion);
        link.deactivate();
        return save(link);
    }

    /** Khóa và kiểm hai bên; trả mã số thuế gốc chung. */
    private String requireSameCompany(UUID customerId, UUID supplierId) {
        Customer customer = customers.findForUpdate(customerId).orElse(null);
        if (customer == null || customer.getStatus() != PartnerStatus.ACTIVE) {
            throw new BusinessException(
                    MasterDataErrorCode.REFERENCE_INACTIVE,
                    "Khách hàng " + customerId + " không có hoặc không đang dùng");
        }
        Supplier supplier = suppliers.findForUpdate(supplierId).orElse(null);
        if (supplier == null || supplier.getStatus() != PartnerStatus.ACTIVE) {
            throw new BusinessException(
                    MasterDataErrorCode.REFERENCE_INACTIVE,
                    "Nhà cung cấp " + supplierId + " không có hoặc không đang dùng");
        }
        String customerRoot = taxRoot(customer.getTaxCode());
        String supplierRoot = taxRoot(supplier.getTaxCode());
        if (customerRoot == null || !customerRoot.equals(supplierRoot)) {
            throw new BusinessException(
                    MasterDataErrorCode.LINK_TAX_CODE_MISMATCH,
                    "Khách hàng \"" + customer.getCode() + "\" và nhà cung cấp \"" + supplier.getCode()
                            + "\" không cùng mã số thuế: liên kết bù trừ chỉ nối hai mặt của cùng một công ty");
        }
        return customerRoot;
    }

    /** 10 chữ số đầu của mã số thuế đã chuẩn hóa ({@code 0101234567-001} → {@code 0101234567}); không có thì {@code null}. */
    static @Nullable String taxRoot(@Nullable String taxCode) {
        if (taxCode == null) {
            return null;
        }
        int dash = taxCode.indexOf('-');
        return dash < 0 ? taxCode : taxCode.substring(0, dash);
    }

    private CustomerSupplierLink save(CustomerSupplierLink link) {
        CustomerSupplierLink saved = links.saveAndFlush(link);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private CustomerSupplierLink load(UUID id, long expectedVersion) {
        CustomerSupplierLink link =
                links.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("liên kết bù trừ", id));
        ETags.requireVersion(link, expectedVersion);
        return link;
    }
}
