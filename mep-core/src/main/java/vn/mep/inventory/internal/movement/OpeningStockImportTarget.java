package vn.mep.inventory.internal.movement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập tồn kho đầu kỳ (mục 11.1, thiết kế GĐ 2 mục 9 và 20): mặt hàng × kho × vị trí × lô, số lượng theo đơn vị cơ sở và
 * <b>giá trị</b> (không phải đơn giá, để tổng bằng đúng số dư tài khoản). Ghi chính thức lập phiếu nhập {@code OPENING} nháp cho từng
 * kho (tối đa {@value #LINES_PER_MOVE} dòng một phiếu), người khác duyệt; không phát sự kiện hạch toán vì bút toán đầu kỳ do chứng từ
 * số dư đầu kỳ của kế toán ghi. Tổng có khớp sổ cái không thì xem ở màn đối chiếu tồn – sổ cái.
 */
@Component
class OpeningStockImportTarget implements ImportTarget {

    static final int LINES_PER_MOVE = 500;

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn(
                    "conversion_date",
                    true,
                    "Ngày chuyển đổi yyyy-mm-dd: ngày đầu tháng, giống nhau ở mọi dòng và trùng chứng từ số dư đầu kỳ",
                    "2026-01-01"),
            new ImportColumn("warehouse_code", true, "Mã kho (không phải kho hàng gửi bán)", "KHO-01"),
            new ImportColumn("item_code", true, "Mã mặt hàng lưu kho", "VT-001"),
            new ImportColumn("location_code", false, "Mã vị trí trong kho", "A-01"),
            new ImportColumn(
                    "lot_no", false, "Số lô hoặc serial; bắt buộc khi mặt hàng theo dõi lô, serial", "L2025-12"),
            new ImportColumn("expiry_date", false, "Hạn dùng của lô yyyy-mm-dd; bắt buộc khi mặt hàng có hạn dùng", ""),
            new ImportColumn("manufactured_on", false, "Ngày sản xuất của lô yyyy-mm-dd", ""),
            new ImportColumn("quantity", true, "Số lượng theo đơn vị cơ sở; mỗi serial một dòng, số lượng 1", "120.5"),
            new ImportColumn("value", true, "Tổng giá trị của dòng, số VND nguyên", "24100000"));

    private final StockMoveService service;
    private final StockMoveRepository moves;
    private final MasterDataApi masterData;
    private final Lots lots;
    private final DataScopes scopes;

    OpeningStockImportTarget(
            StockMoveService service,
            StockMoveRepository moves,
            MasterDataApi masterData,
            Lots lots,
            DataScopes scopes) {
        this.service = service;
        this.moves = moves;
        this.masterData = masterData;
        this.lots = lots;
        this.scopes = scopes;
    }

    private record Row(LocalDate date, WarehouseInfo warehouse, StockMoveService.LineInput line) {}

    private record StockKey(
            UUID item,
            UUID warehouse,
            @Nullable UUID location,
            @Nullable UUID lot) {}

    @Override
    public String kind() {
        return "OPENING_STOCK";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: tồn kho";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Parser parser = new Parser();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            parser.parse(row);
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    public void commit(List<ImportRecord> rows) {
        Parser parser = new Parser();
        Map<UUID, List<Row>> byWarehouse = new LinkedHashMap<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            Row parsed = parser.parse(row);
            if (parsed == null || !row.ok()) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            byWarehouse
                    .computeIfAbsent(parsed.warehouse().id(), id -> new ArrayList<>())
                    .add(parsed);
        }
        for (List<Row> all : byWarehouse.values()) {
            for (int from = 0; from < all.size(); from += LINES_PER_MOVE) {
                List<Row> part = all.subList(from, Math.min(from + LINES_PER_MOVE, all.size()));
                Row first = part.get(0);
                service.create(new StockMoveService.ManualInput(
                        MoveType.OPENING,
                        first.date(),
                        first.warehouse().id(),
                        null,
                        "Tồn kho đầu kỳ, kho " + first.warehouse().code(),
                        part.stream().map(Row::line).toList()));
            }
        }
    }

    /** Kiểm dòng của một lần nạp; giữ trạng thái giữa các dòng (ngày chung, dòng trùng, bộ nhớ đệm tra mã). */
    private final class Parser {

        private final CodeLookup<WarehouseInfo> warehouses = new CodeLookup<>(
                "kho", code -> masterData.warehouseIdByCode(code).flatMap(masterData::warehouse));
        private final CodeLookup<ItemInfo> items = new CodeLookup<>(
                "mặt hàng", code -> masterData.itemIdByCode(code).flatMap(masterData::item));
        private final SeenKeys seen = new SeenKeys();
        private final DataScope writable = scopes.of("inventory.stock-move:create");
        private final SeenKeys serials = new SeenKeys();
        private final Set<StockKey> loaded = new HashSet<>();
        private @Nullable LocalDate date;

        Parser() {
            for (StockMoveRepository.OpeningLine line : moves.openingLines()) {
                loaded.add(
                        new StockKey(line.getItemId(), line.getWarehouseId(), line.getLocationId(), line.getLotId()));
            }
        }

        @Nullable
        Row parse(ImportRowReader row) {
            LocalDate day = row.date("conversion_date", true);
            String warehouseCode = row.text("warehouse_code", 50);
            String itemCode = row.text("item_code", 50);
            String locationCode = row.optionalText("location_code", 50);
            String lotNo = row.optionalText("lot_no", 100);
            LocalDate expiry = row.date("expiry_date", false);
            LocalDate manufactured = row.date("manufactured_on", false);
            BigDecimal quantity = row.quantity("quantity");
            BigDecimal value = row.vnd("value", true);
            if (day != null) {
                checkDate(row, day);
            }
            WarehouseInfo warehouse =
                    warehouseCode == null ? null : warehouses.find(warehouseCode, row, "warehouse_code");
            if (warehouse != null) {
                if (!warehouse.active()) {
                    row.issue("warehouse_code", "kho đã ngừng dùng");
                } else if (warehouse.type() == WarehouseType.CONSIGNMENT) {
                    row.issue("warehouse_code", "hàng vào kho hàng gửi bán chỉ qua phiếu chuyển kho");
                } else if (!writable.contains(warehouse.orgUnitId())) {
                    row.issue("warehouse_code", "kho ngoài phạm vi quyền lập phiếu kho của bạn");
                }
            }
            ItemInfo item = itemCode == null ? null : items.find(itemCode, row, "item_code");
            if (item != null) {
                if (!item.active()) {
                    row.issue("item_code", "mặt hàng đã ngừng dùng");
                }
                if (!item.stocked()) {
                    row.issue("item_code", "dịch vụ không có tồn kho");
                }
            }
            UUID location = null;
            if (locationCode != null && warehouse != null) {
                location = location(row, warehouse, locationCode);
            }
            UUID lot = item == null ? null : lot(row, item, lotNo, expiry, manufactured, quantity);
            if (!row.ok() || day == null || warehouse == null || item == null || quantity == null || value == null) {
                return null;
            }
            Integer same = seen.record(
                    warehouse.id() + "|" + item.id() + "|" + location + "|" + (lotNo == null ? "" : lotNo),
                    row.rowNo());
            if (same != null) {
                row.issue("item_code", "trùng mặt hàng, kho, vị trí, lô với dòng " + same);
                return null;
            }
            boolean trackedNewLot = item.tracking() != ItemTracking.NONE && lot == null;
            if (!trackedNewLot && loaded.contains(new StockKey(item.id(), warehouse.id(), location, lot))) {
                row.issue("item_code", "đã có trên một phiếu tồn đầu kỳ khác: xóa bản nháp hoặc đảo phiếu đó trước");
                return null;
            }
            return new Row(
                    day,
                    warehouse,
                    new StockMoveService.LineInput(
                            null,
                            item.id(),
                            item.baseUomId(),
                            quantity,
                            null,
                            location,
                            null,
                            lotNo,
                            expiry,
                            manufactured,
                            null,
                            null,
                            null,
                            value));
        }

        private void checkDate(ImportRowReader row, LocalDate day) {
            if (day.getDayOfMonth() != 1) {
                row.issue("conversion_date", "phải là ngày đầu tháng");
            }
            if (date == null) {
                date = day;
            } else if (!date.equals(day)) {
                row.issue("conversion_date", "phải giống nhau ở mọi dòng (dòng trước là " + date + ")");
            }
        }

        private @Nullable UUID location(ImportRowReader row, WarehouseInfo warehouse, String code) {
            LocationInfo found = masterData
                    .locationIdByCode(warehouse.id(), code)
                    .flatMap(masterData::location)
                    .orElse(null);
            if (found == null) {
                row.issue("location_code", "không có vị trí \"" + code + "\" trong kho " + warehouse.code());
                return null;
            }
            if (!found.active()) {
                row.issue("location_code", "vị trí đã ngừng dùng");
            }
            return found.id();
        }

        /** Kiểm lô, serial như lúc lập phiếu tay; trả id lô đã có, hoặc {@code null} khi không theo dõi hoặc lô sẽ tạo mới. */
        private @Nullable UUID lot(
                ImportRowReader row,
                ItemInfo item,
                @Nullable String lotNo,
                @Nullable LocalDate expiry,
                @Nullable LocalDate manufactured,
                @Nullable BigDecimal quantity) {
            if (item.tracking() == ItemTracking.NONE) {
                if (lotNo != null) {
                    row.issue("lot_no", "mặt hàng không theo dõi lô, để trống");
                }
                return null;
            }
            boolean serial = item.tracking() == ItemTracking.SERIAL;
            if (lotNo == null) {
                row.issue("lot_no", serial ? "bắt buộc nhập số serial" : "bắt buộc nhập số lô");
                return null;
            }
            if (serial) {
                if (quantity != null && quantity.compareTo(BigDecimal.ONE) != 0) {
                    row.issue("quantity", "mỗi serial một dòng, số lượng phải là 1");
                }
                Integer same = serials.record(item.id() + "|" + lotNo, row.rowNo());
                if (same != null) {
                    row.issue("lot_no", "trùng serial với dòng " + same);
                }
            }
            Optional<Lot> existing = lots.find(item.id(), lotNo);
            if (existing.isEmpty()) {
                if (item.hasExpiry() && expiry == null) {
                    row.issue("expiry_date", "bắt buộc nhập vì mặt hàng có hạn dùng");
                }
                return null;
            }
            Lot lot = existing.get();
            if ((expiry != null && !expiry.equals(lot.getExpiryDate()))
                    || (manufactured != null && !manufactured.equals(lot.getManufacturedOn()))) {
                row.issue("expiry_date", "lô đã có với hạn dùng hoặc ngày sản xuất khác");
            }
            return lot.requireId();
        }
    }
}
