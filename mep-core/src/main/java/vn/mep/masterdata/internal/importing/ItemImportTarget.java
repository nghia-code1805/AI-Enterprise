package vn.mep.masterdata.internal.importing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.item.AccountingGroup;
import vn.mep.masterdata.internal.item.ItemRepository;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemTracking;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.uom.Uom;
import vn.mep.masterdata.internal.uom.UomRepository;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Nhập mặt hàng hàng loạt (ADR 0030): mỗi dòng tạo một mặt hàng qua {@code ItemService.create}; đơn vị cơ sở cho bằng mã đơn vị tính (đã
 * có, đang dùng). Các quy tắc loại hàng, nhóm hạch toán, theo dõi theo lô và hạn dùng dùng đúng hàm kiểm của {@code ItemService}.
 */
@Component
class ItemImportTarget implements ImportTarget {

    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._/-]*$");
    private static final String CODE_HINT =
            "chỉ gồm chữ, số, dấu chấm, gạch dưới, gạch ngang, dấu gạch chéo; bắt đầu bằng chữ hoặc số";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã mặt hàng, duy nhất trong doanh nghiệp, tối đa 50 ký tự", "VT-GO-01"),
            new ImportColumn("name", true, "Tên mặt hàng, tối đa 200 ký tự", "Ván gỗ cao su 18mm"),
            new ImportColumn(
                    "item_type",
                    true,
                    "Loại: RAW_MATERIAL, SEMI_FINISHED, FINISHED_GOOD, MERCHANDISE, TOOL hoặc SERVICE",
                    "RAW_MATERIAL"),
            new ImportColumn(
                    "accounting_group",
                    false,
                    "Nhóm hạch toán (bỏ trống là nhóm mặc định theo loại): RAW_MATERIAL, SEMI_FINISHED, FINISHED_GOODS, MERCHANDISE, TOOLS, SERVICE",
                    "RAW_MATERIAL"),
            new ImportColumn("base_uom_code", true, "Mã đơn vị tính cơ sở (đơn vị đã tạo, đang dùng)", "TAM"),
            new ImportColumn("tracking", false, "Theo dõi: NONE, LOT hoặc SERIAL (bỏ trống là NONE)", "LOT"),
            new ImportColumn(
                    "has_expiry",
                    false,
                    "Có hạn dùng: yes hoặc no (bỏ trống là no); có hạn dùng thì phải theo dõi theo lô",
                    "no"),
            new ImportColumn(
                    "shelf_life_days", false, "Số ngày hạn dùng, 1 đến 36500; chỉ cho mặt hàng có hạn dùng", ""),
            new ImportColumn(
                    "vat_category",
                    false,
                    "Loại thuế GTGT (bỏ trống là STANDARD): STANDARD, REDUCED, ZERO, EXEMPT hoặc NOT_DECLARED",
                    "STANDARD"));

    private final ItemRepository items;
    private final UomRepository uoms;
    private final ItemService service;

    ItemImportTarget(ItemRepository items, UomRepository uoms, ItemService service) {
        this.items = items;
        this.uoms = uoms;
        this.service = service;
    }

    @Override
    public String kind() {
        return "ITEM";
    }

    @Override
    public String displayName() {
        return "Mặt hàng";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.item:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('masterdata.item:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        List<ImportIssue> issues = new ArrayList<>();
        SeenKeys codes = new SeenKeys();
        Map<String, Optional<Uom>> uomCache = new HashMap<>();
        for (ImportRecord record : rows) {
            RowReader row = new RowReader(record);
            Parsed parsed = parse(row);
            if (parsed != null) {
                Integer same = codes.record(parsed.code(), row.rowNo());
                if (same != null) {
                    row.issue("code", "trùng mã với dòng " + same);
                } else if (items.existsByCodeIgnoreCase(parsed.code())) {
                    row.issue("code", "mã đã được dùng");
                }
                resolveUom(parsed.baseUomCode(), uomCache, row);
                checkRules(parsed, row);
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.item:create')")
    public void commit(List<ImportRecord> rows) {
        Map<String, Optional<Uom>> uomCache = new HashMap<>();
        for (ImportRecord record : rows) {
            RowReader row = new RowReader(record);
            Parsed parsed = parse(row);
            Uom uom = parsed == null ? null : resolveUom(parsed.baseUomCode(), uomCache, row);
            if (parsed == null || uom == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(
                    parsed.code(),
                    parsed.name(),
                    parsed.type(),
                    parsed.accountingGroup(),
                    uom.requireId(),
                    parsed.tracking(),
                    parsed.hasExpiry(),
                    parsed.shelfLifeDays(),
                    parsed.vatCategory());
        }
    }

    /** Dùng đúng hàm kiểm của {@code ItemService} để mẫu nhập không nới hay siết hơn việc tạo tay. */
    private static void checkRules(Parsed p, RowReader row) {
        AccountingGroup group = p.accountingGroup() == null ? p.type().defaultAccountingGroup() : p.accountingGroup();
        try {
            ItemService.requireTrackingFits(p.type(), p.tracking(), p.hasExpiry(), p.shelfLifeDays());
        } catch (BusinessException e) {
            row.issue("tracking", e.detail());
        }
        try {
            ItemService.requireGroupFits(p.type(), group);
        } catch (BusinessException e) {
            row.issue("accounting_group", e.detail());
        }
    }

    private @Nullable Uom resolveUom(String code, Map<String, Optional<Uom>> cache, RowReader row) {
        Optional<Uom> found =
                cache.computeIfAbsent(code.toLowerCase(Locale.ROOT), k -> uoms.findByCodeIgnoreCase(code));
        if (found.isEmpty()) {
            row.issue("base_uom_code", "không có đơn vị tính mã \"" + code + "\"");
            return null;
        }
        if (found.get().getStatus() != MasterStatus.ACTIVE) {
            row.issue("base_uom_code", "đơn vị tính \"" + code + "\" đã ngừng dùng");
            return null;
        }
        return found.get();
    }

    private static @Nullable Parsed parse(RowReader row) {
        String code = row.text("code", 50, CODE, CODE_HINT);
        String name = row.text("name", 200, null, "");
        ItemType type = row.enumValue("item_type", ItemType.class, null);
        AccountingGroup group = row.optionalEnum("accounting_group", AccountingGroup.class);
        String uomCode = row.text("base_uom_code", 50, null, "");
        ItemTracking tracking = row.enumValue("tracking", ItemTracking.class, ItemTracking.NONE);
        boolean hasExpiry = row.bool("has_expiry", false);
        Integer shelfLife = row.optionalInteger("shelf_life_days", 1, 36500);
        VatCategory vatCategory = row.optionalEnum("vat_category", VatCategory.class);
        if (!row.ok() || code == null || name == null || type == null || uomCode == null || tracking == null) {
            return null;
        }
        return new Parsed(code, name, type, group, uomCode, tracking, hasExpiry, shelfLife, vatCategory);
    }

    private record Parsed(
            String code,
            String name,
            ItemType type,
            @Nullable AccountingGroup accountingGroup,
            String baseUomCode,
            ItemTracking tracking,
            boolean hasExpiry,
            @Nullable Integer shelfLifeDays,
            @Nullable VatCategory vatCategory) {}
}
