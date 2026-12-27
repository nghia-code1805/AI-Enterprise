package vn.mep.accounting.internal.asset;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Đọc thẻ TSCĐ ({@code accounting.fixed-asset:read}) và đổi tên, bộ phận sử dụng, tài khoản chi phí ({@code :update}; ADR 0038). Thẻ
 * sinh ra khi duyệt chứng từ ghi tăng và đổi hao mòn khi chứng từ khấu hao ghi sổ hay bị đảo, nên không có API tạo hay sửa số liệu.
 */
@Service
public class FixedAssetService {

    static final String TOPIC = "acc.fixed_asset";

    private final FixedAssetRepository assets;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;

    FixedAssetService(FixedAssetRepository assets, OrgUnitDirectory orgUnits, PlatformApi platform) {
        this.assets = assets;
        this.orgUnits = orgUnits;
        this.platform = platform;
    }

    /** Thẻ của tenant, lọc theo bộ phận sử dụng nếu có. */
    @PreAuthorize("hasAuthority('accounting.fixed-asset:read')")
    @Transactional(readOnly = true)
    public Page<FixedAsset> page(@Nullable UUID orgUnitId, Pageable pageable) {
        return orgUnitId == null ? assets.findAll(pageable) : assets.findByOrgUnit(orgUnitId, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.fixed-asset:read')")
    @Transactional(readOnly = true)
    public FixedAsset get(UUID id) {
        return assets.findById(id)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy thẻ tài sản cố định " + id));
    }

    /**
     * Đổi tên, bộ phận sử dụng và tài khoản chi phí khấu hao của thẻ. Chỉ ảnh hưởng chứng từ khấu hao lập sau; chứng từ đã lập giữ
     * dòng đã chép.
     *
     * @throws BusinessException {@code VALIDATION}, {@code ASSET_INVALID}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('accounting.fixed-asset:update')")
    @Transactional
    public FixedAsset update(UUID id, long expectedVersion, String name, UUID orgUnitId, String expenseAccount) {
        FixedAsset asset = assets.findById(id)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy thẻ tài sản cố định " + id));
        ETags.requireVersion(asset, expectedVersion);
        List<FieldViolation> violations = new ArrayList<>();
        if (asset.getStatus() == FixedAssetStatus.CANCELLED) {
            violations.add(new FieldViolation("status", "Thẻ đã hủy vì hóa đơn mua bị đảo, không sửa được."));
        }
        if (asset.getStatus() == FixedAssetStatus.DISPOSED) {
            violations.add(new FieldViolation("status", "Thẻ đã ghi giảm, không sửa được."));
        }
        if (!(expenseAccount.startsWith("627")
                || expenseAccount.startsWith("641")
                || expenseAccount.startsWith("642"))) {
            violations.add(new FieldViolation(
                    "expenseAccount", "Chi phí khấu hao phải là tài khoản bắt đầu bằng 627, 641, 642."));
        }
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Bộ phận sử dụng không có hoặc đã ngừng dùng."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.ASSET_INVALID, "Thẻ tài sản cố định không hợp lệ.", violations);
        }
        asset.reassign(name, orgUnitId, expenseAccount);
        FixedAsset saved = assets.saveAndFlush(asset);
        platform.notifyChange(TOPIC, id);
        return saved;
    }
}
