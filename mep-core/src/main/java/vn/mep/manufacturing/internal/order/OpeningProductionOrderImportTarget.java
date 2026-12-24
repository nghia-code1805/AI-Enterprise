package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.manufacturing.internal.ProducedItems;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Mẫu nhập lệnh sản xuất đang làm đầu kỳ (mục 11.1, thiết kế GĐ 3 mục 10): chỉ phần chưa nhập kho, mỗi dòng tệp một vật tư còn phải xuất;
 * các dòng cùng số lệnh của sổ cũ thành một lệnh nháp ở ngày chuyển đổi. Lệnh đã xuất hết vật tư có đúng một dòng, để trống hai cột vật tư.
 * Công đoạn chép từ quy trình và bắt đầu từ 0 (TK-15). Chi phí dở dang của lệnh nạp riêng ở mẫu {@code OPENING_WIP} sau khi lệnh được duyệt.
 */
@Component
class OpeningProductionOrderImportTarget implements ImportTarget {

    private static final int LINES_PER_ORDER = 200;

    private static final String BLANK_MATERIAL = "lệnh đã xuất hết vật tư chỉ có một dòng, để trống vật tư";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("order_no", true, "Số lệnh ở sổ cũ; các dòng cùng số là một lệnh", "LSX-0125"),
            new ImportColumn(
                    "conversion_date",
                    true,
                    "Ngày chuyển đổi yyyy-mm-dd: ngày đầu tháng, giống nhau ở mọi dòng; là ngày của lệnh trên hệ thống",
                    "2026-01-01"),
            new ImportColumn("workshop_code", true, "Mã phân xưởng thực hiện", "PX-01"),
            new ImportColumn("item_code", true, "Mã sản phẩm làm ra, đã có BOM hiệu lực ở ngày chuyển đổi", "SP-001"),
            new ImportColumn("quantity", true, "Số lượng còn phải nhập kho, theo đơn vị cơ sở", "100"),
            new ImportColumn("material_warehouse_code", true, "Mã kho xuất vật tư", "KHO-VT"),
            new ImportColumn("receipt_warehouse_code", true, "Mã kho nhập sản phẩm", "KHO-TP"),
            new ImportColumn("due_date", true, "Ngày hoàn thành yyyy-mm-dd, không trước ngày chuyển đổi", "2026-01-20"),
            new ImportColumn("material_code", false, "Mã vật tư còn phải xuất; trống khi đã xuất hết", "VT-001"),
            new ImportColumn(
                    "material_quantity", false, "Số vật tư còn phải xuất cho cả lệnh, theo đơn vị cơ sở", "250"));

    private final ProductionOrderService service;
    private final ProductionOrderRepository orders;
    private final BomService boms;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;

    OpeningProductionOrderImportTarget(
            ProductionOrderService service,
            ProductionOrderRepository orders,
            BomService boms,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits) {
        this.service = service;
        this.orders = orders;
        this.boms = boms;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
    }

    /** Phần đầu của lệnh: mọi dòng cùng số lệnh phải giống nhau. */
    private record Head(
            String ref,
            LocalDate date,
            UUID workshop,
            UUID item,
            BigDecimal quantity,
            UUID materialWarehouse,
            UUID receiptWarehouse,
            LocalDate dueDate) {}

    private record Row(Head head, ProductionOrderService.@Nullable MaterialInput material) {}

    @Override
    public String kind() {
        return "OPENING_PRODUCTION_ORDER";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: lệnh sản xuất đang làm";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('manufacturing.order:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('manufacturing.order:create')")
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
    @PreAuthorize("hasAuthority('manufacturing.order:create')")
    public void commit(List<ImportRecord> rows) {
        Parser parser = new Parser();
        Map<String, List<Row>> byOrder = new LinkedHashMap<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            Row parsed = parser.parse(row);
            if (parsed == null || !row.ok()) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            byOrder.computeIfAbsent(key(parsed.head().ref()), ref -> new ArrayList<>())
                    .add(parsed);
        }
        for (List<Row> order : byOrder.values()) {
            Head head = order.get(0).head();
            service.createOpening(
                    new ProductionOrderService.OrderContent(
                            head.workshop(),
                            head.date(),
                            head.item(),
                            head.quantity(),
                            head.materialWarehouse(),
                            head.receiptWarehouse(),
                            head.date(),
                            head.dueDate(),
                            "Lệnh đang làm đầu kỳ, số cũ " + head.ref(),
                            order.stream()
                                    .map(Row::material)
                                    .filter(Objects::nonNull)
                                    .toList(),
                            null),
                    head.ref());
        }
    }

    private static String key(String ref) {
        return ref.toLowerCase(Locale.ROOT);
    }

    /** Kiểm dòng của một lần nạp; giữ trạng thái giữa các dòng (ngày chung, phần đầu của từng lệnh, vật tư trùng, bộ nhớ đệm tra mã). */
    private final class Parser {

        private final CodeLookup<UUID> workshops = new CodeLookup<>("phân xưởng", orgUnits::idByCode);
        private final CodeLookup<UUID> items = new CodeLookup<>("mặt hàng", masterData::itemIdByCode);
        private final CodeLookup<WarehouseInfo> warehouses = new CodeLookup<>(
                "kho", code -> masterData.warehouseIdByCode(code).flatMap(masterData::warehouse));
        private final Map<String, Boolean> loaded = new HashMap<>();
        private final Map<String, Head> heads = new HashMap<>();
        private final Map<String, Integer> lineCounts = new HashMap<>();
        private final Map<String, Boolean> withoutMaterial = new HashMap<>();
        private final SeenKeys seen = new SeenKeys();
        private @Nullable LocalDate date;

        @Nullable
        Row parse(ImportRowReader row) {
            String ref = row.text("order_no", 50);
            LocalDate day = row.date("conversion_date", true);
            String workshopCode = row.text("workshop_code", 50);
            String itemCode = row.text("item_code", 50);
            BigDecimal quantity = row.quantity("quantity");
            UUID materialWarehouse = warehouse(row, "material_warehouse_code");
            UUID receiptWarehouse = warehouse(row, "receipt_warehouse_code");
            LocalDate dueDate = row.date("due_date", true);
            if (day != null) {
                checkDate(row, day);
            }
            if (ref != null && loaded.computeIfAbsent(key(ref), k -> orders.existsByOpeningRef(ref))) {
                row.issue("order_no", "lệnh này đã nạp: xóa bản nháp trước khi nạp lại");
            }
            if (day != null && dueDate != null && dueDate.isBefore(day)) {
                row.issue("due_date", "không được trước ngày chuyển đổi");
            }
            UUID workshop = workshopCode == null ? null : workshops.find(workshopCode, row, "workshop_code");
            if (workshop != null && !masterData.workshopUsable(workshop)) {
                row.issue("workshop_code", "phải là phân xưởng đang dùng");
            }
            UUID item = itemCode == null ? null : items.find(itemCode, row, "item_code");
            if (item != null) {
                checkItem(row, item, day);
            }
            ProductionOrderService.MaterialInput material = material(row, item);
            if (!row.ok()
                    || ref == null
                    || day == null
                    || workshop == null
                    || item == null
                    || quantity == null
                    || materialWarehouse == null
                    || receiptWarehouse == null
                    || dueDate == null) {
                return null;
            }
            Head head = new Head(
                    ref,
                    day,
                    workshop,
                    item,
                    quantity.stripTrailingZeros(),
                    materialWarehouse,
                    receiptWarehouse,
                    dueDate);
            checkOrder(row, head, material);
            return row.ok() ? new Row(head, material) : null;
        }

        private @Nullable UUID warehouse(ImportRowReader row, String column) {
            String code = row.text(column, 50);
            WarehouseInfo warehouse = code == null ? null : warehouses.find(code, row, column);
            if (warehouse == null) {
                return null;
            }
            if (!warehouse.active()) {
                row.issue(column, "kho đã ngừng dùng");
            } else if (warehouse.type() == WarehouseType.CONSIGNMENT) {
                row.issue(column, "không dùng kho hàng gửi bán cho lệnh sản xuất");
            }
            return warehouse.id();
        }

        private void checkItem(ImportRowReader row, UUID item, @Nullable LocalDate day) {
            String problem = ProducedItems.problem(masterData.item(item).orElse(null));
            if (problem != null) {
                row.issue("item_code", problem);
            } else if (day != null && boms.findEffective(item, day).isEmpty()) {
                row.issue("item_code", "chưa có BOM hiệu lực ở ngày chuyển đổi");
            }
        }

        /** Dòng vật tư còn phải xuất, hoặc {@code null} khi cả hai cột trống hay dòng sai. */
        private ProductionOrderService.@Nullable MaterialInput material(ImportRowReader row, @Nullable UUID product) {
            String code = row.optionalText("material_code", 50);
            String number = row.optionalText("material_quantity", 50);
            if (code == null && number == null) {
                return null;
            }
            if (code == null) {
                row.issue("material_code", "cần mã vật tư khi có số lượng vật tư");
                return null;
            }
            UUID item = items.find(code, row, "material_code");
            BigDecimal quantity = row.quantity("material_quantity");
            if (item == null || quantity == null) {
                return null;
            }
            String problem = ProductionOrderService.materialProblem(
                    product == null ? new UUID(0, 0) : product,
                    item,
                    masterData.item(item).orElse(null));
            if (problem != null) {
                row.issue("material_code", problem);
                return null;
            }
            return new ProductionOrderService.MaterialInput(BomLineKind.MATERIAL, item, quantity, null);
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

        /** Các dòng cùng số lệnh có chung phần đầu; mỗi vật tư một dòng. */
        private void checkOrder(
                ImportRowReader row, Head head, ProductionOrderService.@Nullable MaterialInput material) {
            String order = key(head.ref());
            Head first = heads.putIfAbsent(order, head);
            if (first != null) {
                same(row, "workshop_code", first, first.workshop(), head.workshop());
                same(row, "item_code", first, first.item(), head.item());
                same(row, "quantity", first, first.quantity(), head.quantity());
                same(row, "material_warehouse_code", first, first.materialWarehouse(), head.materialWarehouse());
                same(row, "receipt_warehouse_code", first, first.receiptWarehouse(), head.receiptWarehouse());
                same(row, "due_date", first, first.dueDate(), head.dueDate());
            }
            boolean blank = material == null;
            Boolean before = withoutMaterial.putIfAbsent(order, blank);
            if (before != null && (before || blank)) {
                row.issue("material_code", BLANK_MATERIAL);
            }
            if (lineCounts.merge(order, 1, Integer::sum) > LINES_PER_ORDER) {
                row.issue("order_no", "một lệnh tối đa " + LINES_PER_ORDER + " dòng");
            }
            if (material != null) {
                Integer same = seen.record(order + "|" + material.itemId(), row.rowNo());
                if (same != null) {
                    row.issue("material_code", "trùng vật tư với dòng " + same + ": cộng dồn vào một dòng");
                }
            }
        }

        private static void same(ImportRowReader row, String column, Head first, Object expected, Object actual) {
            if (!expected.equals(actual)) {
                row.issue(column, "phải giống các dòng trước của lệnh " + first.ref());
            }
        }
    }
}
