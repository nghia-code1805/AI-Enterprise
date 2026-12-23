package vn.mep.manufacturing.internal.planning;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Thông số hoạch định (thiết kế GĐ 3 mục 4, Q-6): xem ({@code manufacturing.plan:read}), tạo ({@code :create}), sửa ({@code :update}). Mỗi
 * mặt hàng một dòng; mặt hàng không có dòng thì MRP dùng mặc định (có BOM hiệu lực thì tự làm, không thì mua, các số bằng 0).
 */
@Service
public class ItemPlanningService {

    static final String TOPIC = "mfg.item_planning";

    private final ItemPlanningRepository plannings;
    private final MasterDataApi masterData;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;

    ItemPlanningService(
            ItemPlanningRepository plannings,
            MasterDataApi masterData,
            ManufacturingLocks locks,
            PlatformApi platform) {
        this.plannings = plannings;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<ItemPlanning> page(@Nullable UUID itemId, Pageable pageable) {
        return itemId == null ? plannings.findAll(pageable) : plannings.findByItemId(itemId, pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public ItemPlanning get(UUID id) {
        return plannings.findById(id).orElseThrow(() -> notFound(id));
    }

    /** @throws BusinessException {@code ITEM_PLANNING_INVALID} */
    @PreAuthorize("hasAuthority('manufacturing.plan:create')")
    @Transactional
    public ItemPlanning create(UUID itemId, ItemPlanning.Content content) {
        locks.lock(TOPIC);
        ItemInfo item = masterData.item(itemId).orElse(null);
        if (item == null || !item.active() || !item.stocked()) {
            throw invalid("itemId", "Mặt hàng không có, đã ngừng dùng hoặc không lưu kho.");
        }
        if (plannings.existsByItemId(itemId)) {
            throw invalid("itemId", "Mặt hàng " + item.code() + " đã có thông số hoạch định, sửa dòng đã có.");
        }
        check(content);
        return saved(new ItemPlanning(itemId, content));
    }

    /** @throws BusinessException {@code ITEM_PLANNING_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public ItemPlanning update(UUID id, long expectedVersion, ItemPlanning.Content content) {
        ItemPlanning planning = plannings.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(planning, expectedVersion);
        check(content);
        planning.change(content);
        return saved(planning);
    }

    private ItemPlanning saved(ItemPlanning planning) {
        ItemPlanning saved = plannings.saveAndFlush(planning);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static void check(ItemPlanning.Content content) {
        if (content.leadTimeDays() < 0 || content.leadTimeDays() > 1000) {
            throw invalid("leadTimeDays", "Thời gian chờ từ 0 đến 1000 ngày.");
        }
        if (content.safetyStock().signum() < 0) {
            throw invalid("safetyStock", "Tồn an toàn không âm.");
        }
        if (content.lotMultiple() != null && content.lotMultiple().signum() <= 0) {
            throw invalid("lotMultiple", "Bội số lô lớn hơn 0; bỏ trống khi không làm tròn.");
        }
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                ManufacturingErrorCode.ITEM_PLANNING_INVALID,
                "Thông số hoạch định không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy thông số hoạch định " + id);
    }
}
