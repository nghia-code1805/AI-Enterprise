package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.StorageLocation;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập ô cố định, tồn tối thiểu của mặt hàng theo kho (thiết kế GĐ 5 lát 5 mục 9); ô trống giữ nguyên điều đã khai.
 * Phạm vi đơn vị kiểm lúc ghi chính thức, ở {@link ItemWarehouseSettingService}.
 */
@Component
class ItemWarehouseSettingImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("warehouse_code", true, "Mã kho", "KHO-01"),
            new ImportColumn("item_code", true, "Mã mặt hàng lưu kho", "VT-001"),
            new ImportColumn("fixed_location_code", false, "Mã ô dành cho mặt hàng ở kho đó", "A-01"),
            new ImportColumn("min_quantity", false, "Tồn tối thiểu theo đơn vị cơ sở, lớn hơn 0", "500"),
            new ImportColumn(
                    "expiry_warning_days",
                    false,
                    "Báo trước bao nhiêu ngày khi lô sắp hết hạn, 0 đến 3650; chỉ mặt hàng có hạn dùng",
                    "60"));

    private final ItemWarehouseSettingService service;
    private final MasterDataApi masterData;

    ItemWarehouseSettingImportTarget(ItemWarehouseSettingService service, MasterDataApi masterData) {
        this.service = service;
        this.masterData = masterData;
    }

    @Override
    public String kind() {
        return "ITEM_WAREHOUSE_SETTING";
    }

    @Override
    public String displayName() {
        return "Ô cố định, tồn tối thiểu theo kho";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('inventory.item-setting:update')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('inventory.item-setting:update')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Parser parser = new Parser();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            parser.parse(record, row);
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('inventory.item-setting:update')")
    public void commit(List<ImportRecord> rows) {
        Parser parser = new Parser();
        List<ItemWarehouseSettingService.Merge> merges = new ArrayList<>();
        for (ImportRecord record : rows) {
            ItemWarehouseSettingService.Merge merge = parser.parse(record, new ImportRowReader(record));
            if (merge == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            merges.add(merge);
        }
        service.merge(merges);
    }

    private final class Parser {

        private final CodeLookup<WarehouseInfo> warehouses = new CodeLookup<>(
                "kho", code -> masterData.warehouseIdByCode(code).flatMap(masterData::warehouse));
        private final CodeLookup<ItemInfo> items = new CodeLookup<>(
                "mặt hàng", code -> masterData.itemIdByCode(code).flatMap(masterData::item));
        private final Map<UUID, Map<String, StorageLocation>> locations = new HashMap<>();
        private final SeenKeys seen = new SeenKeys();

        ItemWarehouseSettingService.@Nullable Merge parse(ImportRecord record, ImportRowReader row) {
            String warehouseCode = row.text("warehouse_code", 50);
            String itemCode = row.text("item_code", 50);
            String locationCode = row.optionalText("fixed_location_code", 50);
            BigDecimal minimum = record.get("min_quantity") == null ? null : row.quantity("min_quantity");
            Integer days = days(record, row);
            WarehouseInfo warehouse =
                    warehouseCode == null ? null : warehouses.find(warehouseCode, row, "warehouse_code");
            ItemInfo item = itemCode == null ? null : items.find(itemCode, row, "item_code");
            if (item != null && !item.stocked()) {
                row.issue("item_code", "mặt hàng không lưu kho");
            }
            if (item != null && days != null && !item.hasExpiry()) {
                row.issue("expiry_warning_days", "mặt hàng không theo dõi hạn dùng, để trống");
            }
            UUID location = locationCode == null || warehouse == null ? null : location(row, warehouse, locationCode);
            if (locationCode == null
                    && record.get("min_quantity") == null
                    && record.get("expiry_warning_days") == null) {
                row.issue("fixed_location_code", "nhập ít nhất một trong ba cột cấu hình");
            }
            if (!row.ok() || warehouse == null || item == null) {
                return null;
            }
            Integer same = seen.record(warehouse.id() + "/" + item.id(), row.rowNo());
            if (same != null) {
                row.issue("item_code", "trùng kho và mặt hàng với dòng " + same);
                return null;
            }
            return new ItemWarehouseSettingService.Merge(
                    warehouse.id(), item.id(), new ItemWarehouseSettingService.Values(location, minimum, days));
        }

        private @Nullable Integer days(ImportRecord record, ImportRowReader row) {
            if (record.get("expiry_warning_days") == null) {
                return null;
            }
            String message = "phải là số nguyên từ 0 đến " + ItemWarehouseSettingService.MAX_WARNING_DAYS;
            BigDecimal value = row.decimal("expiry_warning_days", false, 0, message);
            if (value == null) {
                return null;
            }
            if (value.compareTo(BigDecimal.valueOf(ItemWarehouseSettingService.MAX_WARNING_DAYS)) > 0) {
                row.issue("expiry_warning_days", message);
                return null;
            }
            return value.intValueExact();
        }

        private @Nullable UUID location(ImportRowReader row, WarehouseInfo warehouse, String code) {
            StorageLocation found =
                    locations.computeIfAbsent(warehouse.id(), this::byCode).get(code.toLowerCase(Locale.ROOT));
            if (found == null) {
                row.issue("fixed_location_code", "không có vị trí \"" + code + "\" trong kho " + warehouse.code());
                return null;
            }
            if (!found.bin()) {
                row.issue("fixed_location_code", "vị trí đã ngừng dùng hoặc còn vị trí con: chọn một ô");
                return null;
            }
            return found.id();
        }

        private Map<String, StorageLocation> byCode(UUID warehouseId) {
            Map<String, StorageLocation> byCode = new HashMap<>();
            for (StorageLocation location : masterData.storageLocations(warehouseId)) {
                byCode.put(location.code().toLowerCase(Locale.ROOT), location);
            }
            return byCode;
        }
    }
}
