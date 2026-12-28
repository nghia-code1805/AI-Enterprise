package vn.mep.masterdata.internal.warehouse;

import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterDataUsageGuard;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TextSearch;

/**
 * Kho (ADR 0028): tạo, sửa, ngừng dùng; quyền {@code masterdata.warehouse:*} kiểm ở đây. Kho thuộc một đơn vị tổ chức đang dùng.
 * Còn tồn ở kho hay chứng từ đang mở trỏ tới kho: kiểm ở GĐ 2, khi module kho (inventory) có dữ liệu.
 */
@Service
public class WarehouseService {

    private static final String LOCK = "md.warehouse";

    private static final String TOPIC = "md.warehouse";

    private final WarehouseRepository warehouses;
    private final LocationRepository locations;
    private final OrgUnitDirectory orgUnits;
    private final MasterDataLocks locks;
    private final PlatformApi platform;
    private final MasterDataUsageGuard usage;

    WarehouseService(
            WarehouseRepository warehouses,
            LocationRepository locations,
            OrgUnitDirectory orgUnits,
            MasterDataLocks locks,
            PlatformApi platform,
            MasterDataUsageGuard usage) {
        this.usage = usage;
        this.warehouses = warehouses;
        this.locations = locations;
        this.orgUnits = orgUnits;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.warehouse:read')")
    @Transactional(readOnly = true)
    public Page<Warehouse> page(@Nullable String q, @Nullable MasterStatus status, Pageable pageable) {
        return TextSearch.of(q).page(warehouses, TextSearch.equal("status", status), pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.warehouse:read')")
    @Transactional(readOnly = true)
    public Warehouse get(UUID id) {
        return warehouses.findById(id).orElseThrow(() -> MasterDataNotFound.of("kho", id));
    }

    @PreAuthorize("hasAuthority('masterdata.warehouse:create')")
    @Transactional
    public Warehouse create(String code, String name, WarehouseType type, UUID orgUnitId, @Nullable String address) {
        locks.lock(LOCK);
        if (warehouses.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(MasterDataErrorCode.CODE_TAKEN, "Mã kho \"" + code + "\" đã được dùng");
        }
        requireActiveOrgUnit(orgUnitId);
        Warehouse saved = warehouses.saveAndFlush(new Warehouse(code, name, type, orgUnitId, address));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('masterdata.warehouse:update')")
    @Transactional
    public Warehouse update(
            UUID id, long expectedVersion, String name, UUID orgUnitId, @Nullable String address, MasterStatus status) {
        locks.lock(LOCK);
        Warehouse warehouse = warehouses.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("kho", id));
        ETags.requireVersion(warehouse, expectedVersion);
        boolean orgChanged = !Objects.equals(warehouse.getOrgUnitId(), orgUnitId);
        boolean reactivating = status == MasterStatus.ACTIVE && warehouse.getStatus() == MasterStatus.INACTIVE;
        if (orgChanged || reactivating) {
            requireActiveOrgUnit(orgUnitId);
        }
        if (status == MasterStatus.INACTIVE
                && warehouse.getStatus() == MasterStatus.ACTIVE
                && locations.existsByWarehouseIdAndStatus(id, MasterStatus.ACTIVE)) {
            throw new BusinessException(
                    MasterDataErrorCode.HAS_ACTIVE_CHILDREN,
                    "Kho \"" + warehouse.getName() + "\" còn vị trí đang dùng; ngừng dùng các vị trí trước");
        }
        if (status == MasterStatus.INACTIVE && warehouse.getStatus() == MasterStatus.ACTIVE) {
            usage.requireDeactivatable(MasterDataKind.WAREHOUSE, id, "kho \"" + warehouse.getName() + "\"");
        }
        warehouse.update(name, orgUnitId, address, status);
        Warehouse saved = warehouses.saveAndFlush(warehouse);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private void requireActiveOrgUnit(UUID orgUnitId) {
        if (!orgUnits.existsActive(orgUnitId)) {
            throw new BusinessException(
                    MasterDataErrorCode.REFERENCE_INACTIVE,
                    "Đơn vị tổ chức của kho đã ngừng dùng hoặc không có trong doanh nghiệp");
        }
    }
}
