package vn.mep.maintenance.internal.equipment;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.AccountingApi;
import vn.mep.accounting.AccountingApi.FixedAssetInfo;
import vn.mep.accounting.AccountingApi.FixedAssetState;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ManufacturingApi.WorkCenterInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Thiết bị (thiết kế GĐ 5 lát 4 mục 3; quyền {@code maintenance.equipment:read|create|update}). */
@Service
public class EquipmentService {

    static final String TOPIC = "mnt.equipment";

    private static final UUID NONE = new UUID(0, 0);

    private final EquipmentRepository equipment;
    private final EquipmentRetirement retirement;
    private final MaintenanceLock lock;
    private final OrgUnitDirectory orgUnits;
    private final ManufacturingApi manufacturing;
    private final AccountingApi accounting;
    private final MasterDataApi masterData;
    private final PlatformApi platform;

    EquipmentService(
            EquipmentRepository equipment,
            EquipmentRetirement retirement,
            MaintenanceLock lock,
            OrgUnitDirectory orgUnits,
            ManufacturingApi manufacturing,
            AccountingApi accounting,
            MasterDataApi masterData,
            PlatformApi platform) {
        this.equipment = equipment;
        this.retirement = retirement;
        this.lock = lock;
        this.orgUnits = orgUnits;
        this.manufacturing = manufacturing;
        this.accounting = accounting;
        this.masterData = masterData;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('maintenance.equipment:read')")
    @Transactional(readOnly = true)
    public Page<Equipment> page(
            @Nullable UUID orgUnitId, @Nullable UUID workCenterId, @Nullable UsageStatus status, Pageable pageable) {
        return equipment.page(orgUnitId, workCenterId, status, pageable);
    }

    /** Thiết bị đang dùng mà thẻ tài sản đã ghi giảm hoặc đã hủy: người phụ trách xem để ngừng dùng (ADR 0070). */
    @PreAuthorize("hasAuthority('maintenance.equipment:read')")
    @Transactional(readOnly = true)
    public Page<Equipment> pageOfWrittenOffAssets(
            @Nullable UUID orgUnitId, @Nullable UUID workCenterId, Pageable pageable) {
        List<UUID> writtenOff = accounting.fixedAssets(equipment.assetsInUse()).stream()
                .filter(card -> card.state() != FixedAssetState.ACTIVE)
                .map(FixedAssetInfo::id)
                .toList();
        return writtenOff.isEmpty()
                ? Page.empty(pageable)
                : equipment.pageInUseOfAssets(writtenOff, orgUnitId, workCenterId, pageable);
    }

    /** Trạng thái thẻ tài sản của các thiết bị, theo id thẻ. */
    @PreAuthorize("hasAuthority('maintenance.equipment:read')")
    @Transactional(readOnly = true)
    public Map<UUID, FixedAssetState> assetStates(Collection<Equipment> machines) {
        Set<UUID> ids = new HashSet<>();
        for (Equipment machine : machines) {
            UUID asset = machine.getFixedAssetId();
            if (asset != null) {
                ids.add(asset);
            }
        }
        return accounting.fixedAssets(ids).stream()
                .collect(Collectors.toMap(FixedAssetInfo::id, FixedAssetInfo::state));
    }

    @PreAuthorize("hasAuthority('maintenance.equipment:read')")
    @Transactional(readOnly = true)
    public Equipment get(UUID id) {
        return find(id);
    }

    /** @throws BusinessException {@code CODE_TAKEN}, {@code EQUIPMENT_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('maintenance.equipment:create')")
    @Transactional
    public Equipment create(String code, Equipment.Content content) {
        lock.acquire();
        if (codeTaken(code)) {
            throw new BusinessException(MaintenanceErrorCode.CODE_TAKEN, "Mã thiết bị \"" + code + "\" đã được dùng.");
        }
        requireValid(violations(content, null));
        masterData.requireWriteScope("maintenance.equipment:create", content.orgUnitId(), "thiết bị " + code);
        return saved(new Equipment(code, content));
    }

    /** @throws BusinessException {@code EQUIPMENT_INVALID}, {@code EQUIPMENT_IN_USE}, {@code CONFLICT}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('maintenance.equipment:update')")
    @Transactional
    public Equipment update(UUID id, long expectedVersion, Equipment.Content content, UsageStatus status) {
        lock.acquire();
        Equipment current = find(id);
        ETags.requireVersion(current, expectedVersion);
        String what = "thiết bị " + current.getCode();
        masterData.requireWriteScope("maintenance.equipment:update", current.getOrgUnitId(), what);
        masterData.requireWriteScope("maintenance.equipment:update", content.orgUnitId(), what);
        if (status == UsageStatus.INACTIVE) {
            if (current.getStatus() == UsageStatus.ACTIVE && equipment.hasOpenOrder(id)) {
                throw new BusinessException(
                        MaintenanceErrorCode.EQUIPMENT_IN_USE,
                        "Thiết bị " + current.getCode() + " còn phiếu bảo trì đang mở.");
            }
            if (current.getStatus() == UsageStatus.ACTIVE && equipment.isDown(id)) {
                throw new BusinessException(
                        MaintenanceErrorCode.EQUIPMENT_IN_USE,
                        "Thiết bị " + current.getCode() + " còn lần dừng máy chưa ghi giờ kết thúc.");
            }
            retirement.retired(id);
        }
        // Ngừng dùng thì không bắt sửa đơn vị hay trung tâm đã ngừng dùng từ trước; đã đổi thì vẫn phải đúng.
        if (status == UsageStatus.ACTIVE || !sameReferences(current, content)) {
            requireValid(violations(content, current));
        }
        current.change(content, status);
        return saved(current);
    }

    boolean codeTaken(String code) {
        return equipment.ofCode(code).isPresent();
    }

    /** Lỗi của nội dung khi thiết bị được dùng; {@code current} là thiết bị đang sửa, trống khi tạo mới. */
    List<FieldViolation> violations(Equipment.Content content, @Nullable Equipment current) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(content.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị không có hoặc đã ngừng dùng."));
        }
        UUID asset = content.fixedAssetId();
        // Thẻ bị hủy hoặc ghi giảm sau khi đã gắn thì giữ nguyên (ADR 0068, 0070); chỉ chặn gắn mới.
        if (asset != null && (current == null || !asset.equals(current.getFixedAssetId()))) {
            accounting
                    .fixedAsset(asset)
                    .ifPresentOrElse(
                            card -> {
                                if (card.state() != FixedAssetState.ACTIVE) {
                                    violations.add(new FieldViolation(
                                            "fixedAssetId",
                                            "Thẻ tài sản cố định " + card.code()
                                                    + (card.state() == FixedAssetState.CANCELLED
                                                            ? " đã hủy."
                                                            : " đã ghi giảm.")));
                                }
                            },
                            () -> violations.add(
                                    new FieldViolation("fixedAssetId", "Không có thẻ tài sản cố định này.")));
        }
        UUID center = content.workCenterId();
        if (center != null) {
            checkWorkCenter(center, content.orgUnitId(), current, violations);
        }
        if (current != null
                && !Objects.equals(current.getWorkCenterId(), center)
                && equipment.hasWorkCenterPlan(current.requireId())) {
            violations.add(new FieldViolation(
                    "workCenterId",
                    "Thiết bị có kế hoạch tính giờ theo trung tâm công việc hiện tại; ngừng kế hoạch đó trước."));
        }
        return violations;
    }

    private void checkWorkCenter(
            UUID center, UUID orgUnitId, @Nullable Equipment current, List<FieldViolation> violations) {
        WorkCenterInfo info = manufacturing.workCenter(center).orElse(null);
        if (info == null || !info.active()) {
            violations.add(new FieldViolation("workCenterId", "Trung tâm công việc không có hoặc đã ngừng dùng."));
            return;
        }
        if (!info.orgUnitId().equals(orgUnitId)) {
            violations.add(
                    new FieldViolation("orgUnitId", "Đơn vị phải là phân xưởng của trung tâm " + info.code() + "."));
        }
        // Kế hoạch tính giờ theo phiếu báo cần trung tâm có đúng một máy: hai máy thì không biết máy nào chạy bao nhiêu
        // giờ.
        boolean shared = equipment.othersActiveAt(center, current == null ? NONE : current.requireId()) > 0;
        if (shared
                && (equipment.hoursCountedAt(center)
                        || (current != null && equipment.hasWorkCenterPlan(current.requireId())))) {
            violations.add(
                    new FieldViolation(
                            "workCenterId",
                            "Trung tâm " + info.code()
                                    + " đang có kế hoạch bảo trì tính giờ theo phiếu báo công đoạn nên chỉ được có một thiết bị."));
        }
    }

    private static boolean sameReferences(Equipment current, Equipment.Content content) {
        return current.getOrgUnitId().equals(content.orgUnitId())
                && Objects.equals(current.getWorkCenterId(), content.workCenterId())
                && Objects.equals(current.getFixedAssetId(), content.fixedAssetId());
    }

    private static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    MaintenanceErrorCode.EQUIPMENT_INVALID, "Thiết bị có " + violations.size() + " lỗi.", violations);
        }
    }

    private Equipment saved(Equipment changed) {
        Equipment saved = equipment.saveAndFlush(changed);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private Equipment find(UUID id) {
        return equipment
                .findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy thiết bị " + id));
    }
}
