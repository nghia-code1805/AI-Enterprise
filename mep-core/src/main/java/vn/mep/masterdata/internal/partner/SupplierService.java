package vn.mep.masterdata.internal.partner;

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
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.TextSearch;

/**
 * Nhà cung cấp (ADR 0028): tạo ở {@code DRAFT}, người khác duyệt thì {@code ACTIVE}; quyền {@code masterdata.supplier:*} kiểm ở
 * đây. Tài khoản ngân hàng của nhà cung cấp (quyền nhạy cảm riêng, mục 10.3) làm ở lát sau.
 */
@Service
public class SupplierService {

    private static final String LOCK = "md.supplier";

    private final SupplierRepository suppliers;
    private final MasterDataLocks locks;
    private final Clock clock;
    private final PlatformApi platform;

    private final MasterDataUsageGuard usage;

    SupplierService(
            SupplierRepository suppliers,
            MasterDataLocks locks,
            Clock clock,
            PlatformApi platform,
            MasterDataUsageGuard usage) {
        this.usage = usage;
        this.suppliers = suppliers;
        this.locks = locks;
        this.clock = clock;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.supplier:read')")
    @Transactional(readOnly = true)
    public Page<Supplier> page(@Nullable String q, @Nullable PartnerStatus status, Pageable pageable) {
        return TextSearch.of(q).page(suppliers, TextSearch.equal("status", status), pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.supplier:read')")
    @Transactional(readOnly = true)
    public Supplier get(UUID id) {
        return suppliers.findById(id).orElseThrow(() -> MasterDataNotFound.of("nhà cung cấp", id));
    }

    @PreAuthorize("hasAuthority('masterdata.supplier:create')")
    @Transactional
    public Supplier create(
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            @Nullable Integer rating) {
        PartnerFields.requirePaymentTermDays(paymentTermDays);
        PartnerFields.requireRating(rating);
        locks.lock(LOCK);
        if (suppliers.existsByCodeIgnoreCaseAndStatusNot(code, PartnerStatus.CANCELLED)) {
            throw new BusinessException(
                    MasterDataErrorCode.CODE_TAKEN, "Mã nhà cung cấp \"" + code + "\" đã được dùng");
        }
        if (taxCode != null && suppliers.existsByTaxCodeAndStatusNot(taxCode, PartnerStatus.CANCELLED)) {
            throw taxCodeTaken(taxCode);
        }
        return save(new Supplier(code, name, taxCode, address, paymentTermDays, rating));
    }

    @PreAuthorize("hasAuthority('masterdata.supplier:update')")
    @Transactional
    public Supplier update(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            @Nullable Integer rating) {
        PartnerFields.requirePaymentTermDays(paymentTermDays);
        PartnerFields.requireRating(rating);
        locks.lock(LOCK);
        Supplier supplier = load(id, expectedVersion);
        supplier.assertEditable(name, taxCode);
        if (taxCode != null && suppliers.existsByTaxCodeAndIdNotAndStatusNot(taxCode, id, PartnerStatus.CANCELLED)) {
            throw taxCodeTaken(taxCode);
        }
        supplier.update(CurrentUser.require().userId(), name, taxCode, address, paymentTermDays, rating);
        return save(supplier);
    }

    /** Duyệt nhà cung cấp {@code DRAFT}: người duyệt khác người tạo và người sửa cuối (kiểm ở {@link Partner#approve}). */
    @PreAuthorize("hasAuthority('masterdata.supplier:approve')")
    @Transactional
    public Supplier approve(UUID id, long expectedVersion) {
        Supplier supplier = load(id, expectedVersion);
        supplier.approve(CurrentUser.require().userId(), clock.instant());
        return save(supplier);
    }

    /** Hủy bản nháp lập sai hoặc không được duyệt: nhả mã và mã số thuế (ADR 0028). */
    @PreAuthorize("hasAuthority('masterdata.supplier:cancel')")
    @Transactional
    public Supplier cancel(UUID id, long expectedVersion) {
        Supplier supplier = load(id, expectedVersion);
        supplier.cancel();
        return save(supplier);
    }

    @PreAuthorize("hasAuthority('masterdata.supplier:update')")
    @Transactional
    public Supplier deactivate(UUID id, long expectedVersion) {
        Supplier supplier = load(id, expectedVersion);
        // GĐ 2 (thiết kế mục 2.6): còn đơn chưa đóng, công nợ đang theo dõi ở chứng từ chưa ghi sổ… thì không ngừng
        // dùng.
        usage.requireDeactivatable(
                MasterDataKind.SUPPLIER, supplier.requireId(), "nhà cung cấp \"" + supplier.getCode() + "\"");
        supplier.deactivate();
        return save(supplier);
    }

    @PreAuthorize("hasAuthority('masterdata.supplier:update')")
    @Transactional
    public Supplier reactivate(UUID id, long expectedVersion) {
        Supplier supplier = load(id, expectedVersion);
        supplier.reactivate();
        return save(supplier);
    }

    /** Ghi rồi báo giao diện (change feed, ADR 0017) trong cùng transaction: hàng chờ duyệt cập nhật qua polling. */
    private Supplier save(Supplier supplier) {
        Supplier saved = suppliers.saveAndFlush(supplier);
        platform.notifyChange("md.supplier", saved.requireId());
        return saved;
    }

    /** Nạp có khóa dòng rồi kiểm phiên bản: hai người duyệt hay sửa cùng lúc xếp hàng, người sau nhận 409. */
    private Supplier load(UUID id, long expectedVersion) {
        Supplier supplier = suppliers.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("nhà cung cấp", id));
        ETags.requireVersion(supplier, expectedVersion);
        return supplier;
    }

    private static BusinessException taxCodeTaken(String taxCode) {
        return new BusinessException(
                MasterDataErrorCode.TAX_CODE_TAKEN, "Mã số thuế " + taxCode + " đã có ở một nhà cung cấp khác");
    }
}
