package vn.mep.masterdata.internal.importing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.item.Item;
import vn.mep.masterdata.internal.item.ItemBarcodeRepository;
import vn.mep.masterdata.internal.item.ItemBarcodeService;
import vn.mep.masterdata.internal.item.ItemRepository;
import vn.mep.masterdata.internal.item.UomConversionRepository;
import vn.mep.masterdata.internal.uom.Uom;
import vn.mep.masterdata.internal.uom.UomRepository;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;

/** Nhập mã vạch của mặt hàng hàng loạt (GĐ 5 lát 5b): mỗi dòng thêm một mã qua {@code ItemBarcodeService.create}. */
@Component
class ItemBarcodeImportTarget implements ImportTarget {

    private static final Pattern CODE = Pattern.compile(ItemBarcodeService.CODE_PATTERN);

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("item_code", true, "Mã mặt hàng (đã tạo, đang dùng)", "VT-GO-01"),
            new ImportColumn(
                    "uom_code",
                    false,
                    "Mã đơn vị tính mà mã vạch này đại diện (hộp, thùng…); bỏ trống là đơn vị cơ sở",
                    "THUNG"),
            new ImportColumn(
                    "barcode",
                    true,
                    "Mã vạch, tối đa 100 ký tự; để cột dạng văn bản để không mất số 0 đầu",
                    "8934567890123"));

    private final ItemRepository items;
    private final UomRepository uoms;
    private final UomConversionRepository conversions;
    private final ItemBarcodeRepository barcodes;
    private final ItemBarcodeService service;

    ItemBarcodeImportTarget(
            ItemRepository items,
            UomRepository uoms,
            UomConversionRepository conversions,
            ItemBarcodeRepository barcodes,
            ItemBarcodeService service) {
        this.items = items;
        this.uoms = uoms;
        this.conversions = conversions;
        this.barcodes = barcodes;
        this.service = service;
    }

    private record Row(UUID itemId, UUID uomId, String code) {}

    @Override
    public String kind() {
        return "ITEM_BARCODE";
    }

    @Override
    public String displayName() {
        return "Mã vạch của mặt hàng";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.item:update')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('masterdata.item:update')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Map<String, Optional<Item>> cache = new HashMap<>();
        Map<String, Integer> seen = new HashMap<>();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            RowReader reader = new RowReader(record);
            Row row = parse(reader, cache);
            if (row != null) {
                // Mã vạch so đúng từng ký tự, khác với mã danh mục.
                Integer same = seen.putIfAbsent(row.code(), reader.rowNo());
                if (same != null) {
                    reader.issue("barcode", "trùng mã với dòng " + same);
                } else if (barcodes.findByCodeAndStatus(row.code(), MasterStatus.ACTIVE)
                        .isPresent()) {
                    reader.issue("barcode", "mã vạch đã được dùng");
                }
            }
            issues.addAll(reader.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.item:update')")
    public void commit(List<ImportRecord> rows) {
        Map<String, Optional<Item>> cache = new HashMap<>();
        for (ImportRecord record : rows) {
            Row row = parse(new RowReader(record), cache);
            if (row == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(row.itemId(), row.uomId(), row.code());
        }
    }

    private @Nullable Row parse(RowReader reader, Map<String, Optional<Item>> cache) {
        String itemCode = reader.text("item_code", 50, null, "");
        String uomCode = reader.optionalText("uom_code", 50, null, "");
        String code = reader.text(
                "barcode",
                ItemBarcodeService.MAX_CODE_LENGTH,
                CODE,
                "chỉ gồm chữ không dấu, số, ký hiệu thường và không mở đầu bằng I|, L| hoặc V|");
        Item item = itemCode == null ? null : item(itemCode, cache, reader);
        UUID uomId = item == null ? null : uom(item, uomCode, reader);
        if (!reader.ok() || item == null || uomId == null || code == null) {
            return null;
        }
        return new Row(item.requireId(), uomId, code);
    }

    private @Nullable Item item(String code, Map<String, Optional<Item>> cache, RowReader reader) {
        Item item = cache.computeIfAbsent(code.toLowerCase(Locale.ROOT), key -> items.findByCodeIgnoreCase(code))
                .orElse(null);
        if (item == null) {
            reader.issue("item_code", "không có mặt hàng mã \"" + code + "\"");
            return null;
        }
        if (item.getStatus() != MasterStatus.ACTIVE) {
            reader.issue("item_code", "mặt hàng \"" + code + "\" đã ngừng dùng");
            return null;
        }
        return item;
    }

    private @Nullable UUID uom(Item item, @Nullable String code, RowReader reader) {
        if (code == null) {
            return item.getBaseUomId();
        }
        UUID uomId = uoms.findByCodeIgnoreCase(code).map(Uom::requireId).orElse(null);
        if (uomId == null) {
            reader.issue("uom_code", "không có đơn vị tính mã \"" + code + "\"");
            return null;
        }
        if (!uomId.equals(item.getBaseUomId())
                && !conversions.existsByItemIdAndUomIdAndStatus(item.requireId(), uomId, MasterStatus.ACTIVE)) {
            reader.issue("uom_code", "mặt hàng không có quy đổi đang dùng cho đơn vị \"" + code + "\"");
            return null;
        }
        return uomId;
    }
}
