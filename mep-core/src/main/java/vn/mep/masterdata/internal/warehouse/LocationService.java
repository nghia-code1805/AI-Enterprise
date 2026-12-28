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
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterDataUsageGuard;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.org.OrgScope;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.TextSearch;

/**
 * Vị trí trong kho: khu → kệ → ô (ADR 0028); quyền {@code masterdata.location:*} kiểm ở đây. Mã duy nhất trong từng kho;
 * cha phải cùng kho, đang dùng và đúng loại. Loại cha luôn "cao" hơn loại con nên cây không thể khép vòng.
 */
@Service
public class LocationService {

    private static final String LOCK = "md.location";

    private static final String TOPIC = "md.location";

    private final LocationRepository locations;
    private final WarehouseRepository warehouses;
    private final MasterDataLocks locks;
    private final OrgScope scope;
    private final PlatformApi platform;
    private final MasterDataUsageGuard usage;

    LocationService(
            LocationRepository locations,
            WarehouseRepository warehouses,
            MasterDataLocks locks,
            OrgScope scope,
            PlatformApi platform,
            MasterDataUsageGuard usage) {
        this.usage = usage;
        this.locations = locations;
        this.warehouses = warehouses;
        this.locks = locks;
        this.scope = scope;
        this.platform = platform;
    }

    /** Danh sách vị trí, của một kho khi {@code warehouseId} khác null. */
    @PreAuthorize("hasAuthority('masterdata.location:read')")
    @Transactional(readOnly = true)
    public Page<Location> page(
            @Nullable String q, @Nullable UUID warehouseId, @Nullable MasterStatus status, Pageable pageable) {
        return TextSearch.of(q)
                .page(
                        locations,
                        TextSearch.<Location>equal("warehouseId", warehouseId).and(TextSearch.equal("status", status)),
                        pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.location:read')")
    @Transactional(readOnly = true)
    public Location get(UUID id) {
        return locations.findById(id).orElseThrow(() -> MasterDataNotFound.of("vị trí", id));
    }

    @PreAuthorize("hasAuthority('masterdata.location:create')")
    @Transactional
    public Location create(
            UUID warehouseId,
            String code,
            String name,
            LocationType type,
            @Nullable UUID parentId,
            @Nullable Integer pickOrder) {
        locks.lock(LOCK);
        Warehouse warehouse = warehouses.findForShare(warehouseId).orElseThrow(LocationService::warehouseInactive);
        if (warehouse.getStatus() != MasterStatus.ACTIVE) {
            throw warehouseInactive();
        }
        requireWarehouseScope("masterdata.location:create", warehouse);
        if (locations.existsByWarehouseIdAndCodeIgnoreCase(warehouseId, code)) {
            throw new BusinessException(
                    MasterDataErrorCode.CODE_TAKEN, "Mã vị trí \"" + code + "\" đã được dùng trong kho này");
        }
        requireParentFits(warehouseId, type, parentId);
        Location saved = locations.saveAndFlush(new Location(warehouseId, code, name, type, parentId, pickOrder));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('masterdata.location:update')")
    @Transactional
    public Location update(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable UUID parentId,
            MasterStatus status,
            @Nullable Integer pickOrder) {
        locks.lock(LOCK);
        Location location = locations.findById(id).orElseThrow(() -> MasterDataNotFound.of("vị trí", id));
        Warehouse owner =
                warehouses.findById(location.getWarehouseId()).orElseThrow(LocationService::warehouseInactive);
        requireWarehouseScope("masterdata.location:update", owner);
        ETags.requireVersion(location, expectedVersion);
        boolean parentChanged = !Objects.equals(location.getParentId(), parentId);
        boolean reactivating = status == MasterStatus.ACTIVE && location.getStatus() == MasterStatus.INACTIVE;
        if (parentChanged || reactivating) {
            // Vị trí đang dùng phải thuộc kho đang dùng, kể cả khi bật lại một khu (gốc, không có cha để kiểm).
            Warehouse warehouse =
                    warehouses.findForShare(location.getWarehouseId()).orElseThrow(LocationService::warehouseInactive);
            if (warehouse.getStatus() != MasterStatus.ACTIVE) {
                throw warehouseInactive();
            }
            requireParentFits(location.getWarehouseId(), location.getLocationType(), parentId);
        }
        if (status == MasterStatus.INACTIVE
                && location.getStatus() == MasterStatus.ACTIVE
                && locations.existsByParentIdAndStatus(id, MasterStatus.ACTIVE)) {
            throw new BusinessException(
                    MasterDataErrorCode.HAS_ACTIVE_CHILDREN,
                    "Vị trí \"" + location.getName() + "\" còn vị trí con đang dùng; ngừng dùng các vị trí con trước");
        }
        if (status == MasterStatus.INACTIVE && location.getStatus() == MasterStatus.ACTIVE) {
            // Khóa dòng vị trí trước khi hỏi: phiếu kho chọn vị trí giữ khóa chia sẻ trên dòng này.
            locations.findForUpdate(id);
            usage.requireDeactivatable(MasterDataKind.LOCATION, id, "vị trí \"" + location.getName() + "\"");
        }
        location.update(name, parentId, status, pickOrder);
        Location saved = locations.saveAndFlush(location);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /** Quyền ghi vị trí theo phạm vi đơn vị: thủ kho chỉ ghi vị trí của kho thuộc đơn vị mình được giao (mục 10.1). */
    private void requireWarehouseScope(String permission, Warehouse warehouse) {
        scope.requireWriteScope(permission, warehouse.getOrgUnitId(), "kho \"" + warehouse.getName() + "\"");
    }

    private void requireParentFits(UUID warehouseId, LocationType type, @Nullable UUID parentId) {
        if (type == LocationType.ZONE) {
            if (parentId != null) {
                throw parentInvalid("Khu là gốc của kho, không có vị trí cha");
            }
            return;
        }
        if (parentId == null) {
            throw parentInvalid("Vị trí loại " + type + " phải thuộc một vị trí cha");
        }
        Location parent =
                locations.findById(parentId).orElseThrow(() -> parentInvalid("Vị trí cha không có trong doanh nghiệp"));
        if (!parent.getWarehouseId().equals(warehouseId)) {
            throw parentInvalid("Vị trí cha phải ở cùng kho");
        }
        if (parent.getStatus() != MasterStatus.ACTIVE) {
            throw new BusinessException(MasterDataErrorCode.REFERENCE_INACTIVE, "Vị trí cha đã ngừng dùng");
        }
        if (!type.allowedParents().contains(parent.getLocationType())) {
            throw parentInvalid("Vị trí loại " + type + " không đặt được dưới vị trí loại " + parent.getLocationType());
        }
    }

    private static BusinessException parentInvalid(String detail) {
        return new BusinessException(MasterDataErrorCode.PARENT_INVALID, detail);
    }

    private static BusinessException warehouseInactive() {
        return new BusinessException(
                MasterDataErrorCode.REFERENCE_INACTIVE, "Kho đã ngừng dùng hoặc không có trong doanh nghiệp");
    }
}
