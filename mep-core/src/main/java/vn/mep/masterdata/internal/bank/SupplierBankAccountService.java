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
import vn.mep.masterdata.internal.partner.PartnerStatus;
import vn.mep.masterdata.internal.partner.Supplier;
import vn.mep.masterdata.internal.partner.SupplierRepository;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;

/**
 * Tài khoản ngân hàng của nhà cung cấp (ADR 0036): xem ({@code masterdata.supplier-bank-account:read}, nhạy cảm), thêm, sửa,
 * ngừng dùng và dùng lại (cùng quyền {@code :update}, nhạy cảm, bắt buộc đăng nhập hai lớp). Tài khoản gắn nhà cung cấp chưa
 * ngừng dùng (bản nháp chờ duyệt vẫn nhập được để người lập chuẩn bị sẵn), mỗi nhà cung cấp một tài khoản đang dùng cho mỗi số
 * tài khoản. Đổi ngân hàng, số tài khoản hoặc chủ tài khoản đặt lại {@code detailsChangedAt}, căn cứ của quy tắc 7 ngày (mục 10.3).
 */
@Service
public class SupplierBankAccountService {

    static final String TOPIC = "md.supplier_bank_account";
    private static final String LOCK = "md.supplier_bank_account";

    private final SupplierBankAccountRepository accounts;
    private final SupplierRepository suppliers;
    private final MasterDataLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    SupplierBankAccountService(
            SupplierBankAccountRepository accounts,
            SupplierRepository suppliers,
            MasterDataLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.accounts = accounts;
        this.suppliers = suppliers;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('masterdata.supplier-bank-account:read')")
    @Transactional(readOnly = true)
    public Page<SupplierBankAccount> page(UUID supplierId, Pageable pageable) {
        requireSupplierExists(supplierId);
        return accounts.findBySupplierId(supplierId, pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.supplier-bank-account:read')")
    @Transactional(readOnly = true)
    public SupplierBankAccount get(UUID supplierId, UUID id) {
        return owned(supplierId, id);
    }

    @PreAuthorize("hasAuthority('masterdata.supplier-bank-account:update')")
    @Transactional
    public SupplierBankAccount create(UUID supplierId, String bankName, String accountNo, String accountHolder) {
        locks.lock(LOCK);
        requireSupplierOpen(supplierId);
        String number = accountNo.strip();
        if (accounts.existsBySupplierIdAndAccountNoIgnoreCaseAndStatus(supplierId, number, MasterStatus.ACTIVE)) {
            throw taken();
        }
        SupplierBankAccount saved = accounts.saveAndFlush(
                new SupplierBankAccount(supplierId, bankName.strip(), number, accountHolder.strip(), clock.instant()));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /** Sửa thông tin và/hoặc trạng thái; cần phiên bản hiện tại ({@code If-Match}). */
    @PreAuthorize("hasAuthority('masterdata.supplier-bank-account:update')")
    @Transactional
    public SupplierBankAccount update(
            UUID supplierId,
            UUID id,
            long expectedVersion,
            String bankName,
            String accountNo,
            String accountHolder,
            MasterStatus status) {
        locks.lock(LOCK);
        SupplierBankAccount account = owned(supplierId, id);
        ETags.requireVersion(account, expectedVersion);
        String number = accountNo.strip();
        if (status == MasterStatus.ACTIVE) {
            requireSupplierOpen(supplierId);
            if (accounts.existsBySupplierIdAndAccountNoIgnoreCaseAndStatusAndIdNot(
                    supplierId, number, MasterStatus.ACTIVE, id)) {
                throw taken();
            }
        }
        account.changeDetails(bankName.strip(), number, accountHolder.strip(), clock.instant());
        account.changeStatus(status);
        SupplierBankAccount saved = accounts.saveAndFlush(account);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    private SupplierBankAccount owned(UUID supplierId, UUID id) {
        SupplierBankAccount account =
                accounts.findById(id).orElseThrow(() -> MasterDataNotFound.of("tài khoản ngân hàng nhà cung cấp", id));
        if (!account.getSupplierId().equals(supplierId)) {
            throw MasterDataNotFound.of("tài khoản ngân hàng nhà cung cấp", id);
        }
        return account;
    }

    private void requireSupplierExists(UUID supplierId) {
        if (!suppliers.existsById(supplierId)) {
            throw MasterDataNotFound.of("nhà cung cấp", supplierId);
        }
    }

    private void requireSupplierOpen(UUID supplierId) {
        Supplier supplier =
                suppliers.findForShare(supplierId).orElseThrow(() -> MasterDataNotFound.of("nhà cung cấp", supplierId));
        if (supplier.getStatus() == PartnerStatus.INACTIVE || supplier.getStatus() == PartnerStatus.CANCELLED) {
            throw new BusinessException(
                    MasterDataErrorCode.REFERENCE_INACTIVE, "Nhà cung cấp đã ngừng dùng hoặc đã hủy");
        }
    }

    private static BusinessException taken() {
        return new BusinessException(
                MasterDataErrorCode.CODE_TAKEN, "Nhà cung cấp đã có tài khoản đang dùng với số tài khoản này");
    }
}
