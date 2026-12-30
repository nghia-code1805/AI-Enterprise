package vn.mep.masterdata.internal.item;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterDataUsageGuard;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.uom.Uom;
import vn.mep.masterdata.internal.uom.UomRepository;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelDirectory;
import vn.mep.platform.kernel.TextSearch;

/**
 * Mặt hàng (ADR 0028); quyền {@code masterdata.item:*} kiểm ở đây. Tạo và sửa thẳng, không duyệt. Đơn vị tính cơ sở chọn khi tạo
 * (giữ khóa chia sẻ trên dòng đơn vị, nên đơn vị không bị ngừng dùng giữa chừng); loại, đơn vị, cách theo dõi và hạn dùng không
 * đổi sau đó.
 */
@Service
public class ItemService {

    private static final String LOCK = "md.item";
    private static final String TOPIC = "md.item";

    private final ItemRepository items;
    private final UomRepository uoms;
    private final MasterDataLocks locks;
    private final PlatformApi platform;

    private final MasterDataUsageGuard usage;
    private final UomConversionRepository conversions;
    private final LabelDirectory labels;

    ItemService(
            ItemRepository items,
            UomRepository uoms,
            MasterDataLocks locks,
            PlatformApi platform,
            MasterDataUsageGuard usage,
            UomConversionRepository conversions,
            LabelDirectory labels) {
        this.usage = usage;
        this.conversions = conversions;
        this.labels = labels;
        this.items = items;
        this.uoms = uoms;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.item:read')")
    @Transactional(readOnly = true)
    public Page<Item> page(
            @Nullable String q, @Nullable MasterStatus status, @Nullable ItemType itemType, Pageable pageable) {
        return TextSearch.of(q)
                .page(
                        items,
                        TextSearch.<Item>equal("status", status).and(TextSearch.equal("itemType", itemType)),
                        pageable);
    }

    /** Mặt hàng kèm các đơn vị tính dùng được, đơn vị cơ sở đứng đầu. */
    public record ItemWithUoms(Item item, List<EntityLabel> uoms) {}

    /**
     * Tra nhiều mặt hàng theo mã một lần, không phân biệt hoa thường, ở mọi trạng thái; mã không có thì vắng trong kết quả. Cho việc dán dòng
     * hàng từ bảng tính. Tên đơn vị tính không cần quyền xem quy đổi: ai cũng tra được (ADR 0072), và hệ số không nằm trong kết quả.
     */
    @PreAuthorize("hasAuthority('masterdata.item:read')")
    @Transactional(readOnly = true)
    public List<ItemWithUoms> byCodes(Collection<String> codes) {
        List<Item> found = items.findByLowerCodeIn(codes.stream()
                .map(code -> code.strip().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet()));
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, Set<UUID>> uomsOf = new HashMap<>();
        found.forEach(item -> uomsOf.put(item.requireId(), new LinkedHashSet<>(List.of(item.getBaseUomId()))));
        conversions
                .findByItemIdInAndStatus(uomsOf.keySet(), MasterStatus.ACTIVE)
                .forEach(conversion -> uomsOf.computeIfAbsent(conversion.getItemId(), id -> new LinkedHashSet<>())
                        .add(conversion.getUomId()));
        Map<UUID, EntityLabel> names = labels.labels(
                "UOM", uomsOf.values().stream().flatMap(Set::stream).toList());
        return found.stream()
                .map(item -> new ItemWithUoms(
                        item,
                        uomsOf.getOrDefault(item.requireId(), Set.of()).stream()
                                .flatMap(id -> Optional.ofNullable(names.get(id)).stream())
                                .toList()))
                .toList();
    }

    @PreAuthorize("hasAuthority('masterdata.item:read')")
    @Transactional(readOnly = true)
    public Item get(UUID id) {
        return items.findById(id).orElseThrow(() -> MasterDataNotFound.of("mặt hàng", id));
    }

    @PreAuthorize("hasAuthority('masterdata.item:create')")
    @Transactional
    public Item create(
            String code,
            String name,
            ItemType type,
            @Nullable AccountingGroup accountingGroup,
            UUID baseUomId,
            ItemTracking tracking,
            boolean hasExpiry,
            @Nullable Integer shelfLifeDays) {
        return create(code, name, type, accountingGroup, baseUomId, tracking, hasExpiry, shelfLifeDays, null);
    }

    /** Như trên, kèm loại thuế GTGT ({@code null} là {@link VatCategory#STANDARD}; GĐ 2, D-19). */
    @PreAuthorize("hasAuthority('masterdata.item:create')")
    @Transactional
    public Item create(
            String code,
            String name,
            ItemType type,
            @Nullable AccountingGroup accountingGroup,
            UUID baseUomId,
            ItemTracking tracking,
            boolean hasExpiry,
            @Nullable Integer shelfLifeDays,
            @Nullable VatCategory vatCategory) {
        locks.lock(LOCK);
        if (items.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(MasterDataErrorCode.CODE_TAKEN, "Mã mặt hàng \"" + code + "\" đã được dùng");
        }
        requireTrackingFits(type, tracking, hasExpiry, shelfLifeDays);
        AccountingGroup group = accountingGroup == null ? type.defaultAccountingGroup() : accountingGroup;
        requireGroupFits(type, group);
        requireActiveUomShared(baseUomId);
        Item saved = items.saveAndFlush(new Item(
                code,
                name,
                type,
                group,
                baseUomId,
                tracking,
                hasExpiry,
                shelfLifeDays,
                vatCategory == null ? VatCategory.STANDARD : vatCategory));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('masterdata.item:update')")
    @Transactional
    public Item update(
            UUID id,
            long expectedVersion,
            String name,
            AccountingGroup accountingGroup,
            @Nullable Integer shelfLifeDays,
            MasterStatus status) {
        return update(id, expectedVersion, name, accountingGroup, shelfLifeDays, status, null);
    }

    /**
     * Như trên, kèm loại thuế GTGT ({@code null} là giữ nguyên). Đổi nhóm hạch toán của mặt hàng đã có tồn hay phiếu kho, hoặc
     * ngừng dùng mặt hàng còn đang được dùng, bị chặn (GĐ 2, thiết kế mục 2.6, 2.7).
     */
    @PreAuthorize("hasAuthority('masterdata.item:update')")
    @Transactional
    public Item update(
            UUID id,
            long expectedVersion,
            String name,
            AccountingGroup accountingGroup,
            @Nullable Integer shelfLifeDays,
            MasterStatus status,
            @Nullable VatCategory vatCategory) {
        Item item = items.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("mặt hàng", id));
        ETags.requireVersion(item, expectedVersion);
        if (accountingGroup != item.getAccountingGroup()) {
            usage.requireAccountingGroupChangeable(id);
        }
        if (status == MasterStatus.INACTIVE && item.getStatus() == MasterStatus.ACTIVE) {
            usage.requireDeactivatable(MasterDataKind.ITEM, id, "mặt hàng \"" + item.getCode() + "\"");
        }
        requireTrackingFits(item.getItemType(), item.getTracking(), item.isHasExpiry(), shelfLifeDays);
        requireGroupFits(item.getItemType(), accountingGroup);
        if (status == MasterStatus.ACTIVE && item.getStatus() == MasterStatus.INACTIVE) {
            // Bật lại thì đơn vị cơ sở phải còn dùng được, như lúc tạo.
            requireActiveUomShared(item.getBaseUomId());
        }
        item.update(
                name,
                accountingGroup,
                shelfLifeDays,
                status,
                vatCategory == null ? item.getVatCategory() : vatCategory);
        Item saved = items.saveAndFlush(item);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private void requireActiveUomShared(UUID uomId) {
        Uom uom = uoms.findForShare(uomId).orElseThrow(ItemService::uomInactive);
        if (uom.getStatus() != MasterStatus.ACTIVE) {
            throw uomInactive();
        }
    }

    /** Nhóm dịch vụ chỉ cho mặt hàng dịch vụ và ngược lại (khớp {@code item_service_group_ck}). */
    public static void requireGroupFits(ItemType type, AccountingGroup group) {
        if ((type == ItemType.SERVICE) != (group == AccountingGroup.SERVICE)) {
            throw trackingInvalid(
                    type == ItemType.SERVICE
                            ? "Dịch vụ phải thuộc nhóm hạch toán dịch vụ"
                            : "Nhóm hạch toán dịch vụ chỉ dành cho mặt hàng loại dịch vụ");
        }
    }

    public static void requireTrackingFits(
            ItemType type, ItemTracking tracking, boolean hasExpiry, @Nullable Integer shelfLifeDays) {
        if (type == ItemType.SERVICE && (tracking != ItemTracking.NONE || hasExpiry)) {
            throw trackingInvalid("Dịch vụ không có tồn kho: không theo dõi theo lô, số seri và không có hạn dùng");
        }
        if (hasExpiry && tracking != ItemTracking.LOT) {
            throw trackingInvalid("Mặt hàng có hạn dùng phải theo dõi theo lô (mỗi lô một hạn dùng)");
        }
        if (shelfLifeDays != null && !hasExpiry) {
            throw trackingInvalid("Số ngày hạn dùng chỉ đặt cho mặt hàng có hạn dùng");
        }
    }

    private static BusinessException trackingInvalid(String detail) {
        return new BusinessException(MasterDataErrorCode.ITEM_INVALID, detail);
    }

    private static BusinessException uomInactive() {
        return new BusinessException(
                MasterDataErrorCode.REFERENCE_INACTIVE, "Đơn vị tính đã ngừng dùng hoặc không có trong doanh nghiệp");
    }
}
