package vn.mep.purchasing.internal.order;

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
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Mẫu nhập đơn mua đang dở đầu kỳ (mục 11.1, thiết kế GĐ 2 mục 9 và 20): chỉ phần chưa nhận, mỗi dòng tệp một dòng đơn, các dòng cùng số đơn
 * của sổ cũ thành một đơn nháp ở ngày chuyển đổi. Đơn không sinh bút toán, duyệt và nhận hàng như đơn thường; người khác người tải tệp duyệt.
 */
@Component
class OpeningPurchaseOrderImportTarget implements ImportTarget {

    private static final int LINES_PER_ORDER = 200;

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("order_no", true, "Số đơn ở sổ cũ; các dòng cùng số là một đơn", "DH-0125"),
            new ImportColumn(
                    "conversion_date",
                    true,
                    "Ngày chuyển đổi yyyy-mm-dd: ngày đầu tháng, giống nhau ở mọi dòng; là ngày của đơn trên hệ thống",
                    "2026-01-01"),
            new ImportColumn("supplier_code", true, "Mã nhà cung cấp đã duyệt, đang dùng", "NCC-001"),
            new ImportColumn("warehouse_code", true, "Mã kho nhận", "KHO-01"),
            new ImportColumn("org_unit_code", false, "Mã đơn vị mua hàng; trống thì lấy đơn vị của kho", ""),
            new ImportColumn("item_code", true, "Mã mặt hàng lưu kho", "VT-001"),
            new ImportColumn("uom_code", true, "Mã đơn vị tính của số lượng và đơn giá", "CAI"),
            new ImportColumn("quantity", true, "Số lượng còn chưa nhận", "20"),
            new ImportColumn("unit_price", true, "Đơn giá trước thuế, tối đa bốn chữ số lẻ", "150000"),
            new ImportColumn("discount_amount", false, "Chiết khấu của phần chưa nhận, số VND nguyên, trống là 0", ""));

    /** Trường của dòng đơn trong lỗi của phần tính dòng, theo cột của tệp. */
    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "itemId", "item_code",
            "uomId", "uom_code",
            "quantity", "quantity",
            "unitPrice", "unit_price",
            "discountAmount", "discount_amount");

    private final PurchaseOrderService service;
    private final PurchaseOrderRepository orders;
    private final PurchaseOrderPricing pricing;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final DataScopes scopes;

    OpeningPurchaseOrderImportTarget(
            PurchaseOrderService service,
            PurchaseOrderRepository orders,
            PurchaseOrderPricing pricing,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            DataScopes scopes) {
        this.service = service;
        this.orders = orders;
        this.pricing = pricing;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.scopes = scopes;
    }

    /** Phần đầu của đơn: mọi dòng cùng số đơn phải giống nhau. */
    private record Head(String ref, LocalDate date, UUID partner, UUID warehouse, UUID unit) {}

    private record Row(Head head, PurchaseOrderService.LineInput line) {}

    @Override
    public String kind() {
        return "OPENING_PURCHASE_ORDER";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: đơn mua đang dở";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('purchasing.order:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('purchasing.order:create')")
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
    @PreAuthorize("hasAuthority('purchasing.order:create')")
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
                    new PurchaseOrderService.OrderContent(
                            head.unit(),
                            head.date(),
                            head.partner(),
                            head.warehouse(),
                            "Đơn mua đang dở đầu kỳ, số cũ " + head.ref(),
                            order.stream().map(Row::line).toList()),
                    head.ref());
        }
    }

    private static String key(String ref) {
        return ref.toLowerCase(Locale.ROOT);
    }

    /** Kiểm dòng của một lần nạp; giữ trạng thái giữa các dòng (ngày chung, phần đầu của từng đơn, dòng trùng, bộ nhớ đệm tra mã). */
    private final class Parser {

        private final CodeLookup<UUID> partners = new CodeLookup<>("nhà cung cấp", masterData::supplierIdByCode);
        private final CodeLookup<WarehouseInfo> warehouses = new CodeLookup<>(
                "kho", code -> masterData.warehouseIdByCode(code).flatMap(masterData::warehouse));
        private final CodeLookup<UUID> units = new CodeLookup<>("đơn vị", orgUnits::idByCode);
        private final CodeLookup<UUID> items = new CodeLookup<>("mặt hàng", masterData::itemIdByCode);
        private final CodeLookup<UUID> uoms = new CodeLookup<>("đơn vị tính", masterData::uomIdByCode);
        private final Map<String, Boolean> loaded = new HashMap<>();
        private final Map<String, Head> heads = new HashMap<>();
        private final Map<String, Integer> lineCounts = new HashMap<>();
        private final SeenKeys seen = new SeenKeys();
        private final DataScope writable = scopes.of(PurchaseOrderService.CREATE);
        private @Nullable LocalDate date;

        @Nullable
        Row parse(ImportRowReader row) {
            String ref = row.text("order_no", 50);
            LocalDate day = row.date("conversion_date", true);
            String partnerCode = row.text("supplier_code", 50);
            String warehouseCode = row.text("warehouse_code", 50);
            String unitCode = row.optionalText("org_unit_code", 50);
            String itemCode = row.text("item_code", 50);
            String uomCode = row.text("uom_code", 50);
            BigDecimal quantity = row.quantity("quantity");
            BigDecimal unitPrice = row.unitPrice("unit_price");
            BigDecimal discount = row.vnd("discount_amount", false);
            if (day != null) {
                checkDate(row, day);
            }
            if (ref != null && loaded.computeIfAbsent(key(ref), k -> orders.existsByOpeningRef(ref))) {
                row.issue("order_no", "đơn này đã nạp: xóa bản nháp trước khi nạp lại");
            }
            UUID partner = partnerCode == null ? null : partners.find(partnerCode, row, "supplier_code");
            if (partner != null && !masterData.supplierUsable(partner)) {
                row.issue("supplier_code", "nhà cung cấp chưa duyệt hoặc đã ngừng dùng");
            }
            WarehouseInfo warehouse =
                    warehouseCode == null ? null : warehouses.find(warehouseCode, row, "warehouse_code");
            if (warehouse != null && !warehouse.active()) {
                row.issue("warehouse_code", "kho đã ngừng dùng");
            } else if (warehouse != null && warehouse.type() == WarehouseType.CONSIGNMENT) {
                row.issue("warehouse_code", "không nhận hàng mua thẳng vào kho hàng gửi bán");
            }
            UUID unit = unitCode == null
                    ? (warehouse == null ? null : warehouse.orgUnitId())
                    : units.find(unitCode, row, "org_unit_code");
            if (unit != null && !orgUnits.existsActive(unit)) {
                row.issue("org_unit_code", "đơn vị đã ngừng dùng");
            } else if (unit != null && !writable.contains(unit)) {
                row.issue("org_unit_code", "đơn vị của đơn ngoài phạm vi quyền lập đơn mua của bạn");
            }
            UUID item = itemCode == null ? null : items.find(itemCode, row, "item_code");
            UUID uom = uomCode == null ? null : uoms.find(uomCode, row, "uom_code");
            if (!row.ok()
                    || ref == null
                    || day == null
                    || partner == null
                    || warehouse == null
                    || unit == null
                    || item == null
                    || uom == null
                    || quantity == null
                    || unitPrice == null) {
                return null;
            }
            PurchaseOrderService.LineInput line =
                    new PurchaseOrderService.LineInput(item, uom, quantity, unitPrice, discount, null);
            List<FieldViolation> violations = new ArrayList<>();
            pricing.compute(day, List.of(line), violations);
            for (FieldViolation violation : violations) {
                String field = violation.field().substring(violation.field().indexOf('.') + 1);
                row.issue(COLUMN_OF_FIELD.getOrDefault(field, "item_code"), violation.message());
            }
            Head head = new Head(ref, day, partner, warehouse.id(), unit);
            checkOrder(row, head, line);
            return row.ok() ? new Row(head, line) : null;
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

        /** Các dòng cùng số đơn có chung phần đầu; một mặt hàng cùng đơn vị tính và đơn giá chỉ một dòng. */
        private void checkOrder(ImportRowReader row, Head head, PurchaseOrderService.LineInput line) {
            String order = key(head.ref());
            Head first = heads.putIfAbsent(order, head);
            if (first != null) {
                String differs = "phải giống các dòng trước của đơn " + head.ref();
                if (!first.partner().equals(head.partner())) {
                    row.issue("supplier_code", differs);
                }
                if (!first.warehouse().equals(head.warehouse())) {
                    row.issue("warehouse_code", differs);
                }
                if (!first.unit().equals(head.unit())) {
                    row.issue("org_unit_code", differs);
                }
            }
            if (lineCounts.merge(order, 1, Integer::sum) > LINES_PER_ORDER) {
                row.issue("order_no", "một đơn tối đa " + LINES_PER_ORDER + " dòng");
            }
            Integer same = seen.record(
                    order + "|" + line.itemId() + "|" + line.uomId() + "|"
                            + Objects.requireNonNull(line.unitPrice(), "unitPrice")
                                    .stripTrailingZeros(),
                    row.rowNo());
            if (same != null) {
                row.issue(
                        "item_code",
                        "trùng mặt hàng, đơn vị tính, đơn giá với dòng " + same + ": cộng dồn vào một dòng");
            }
        }
    }
}
