package vn.mep.sales.internal.order;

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
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/**
 * Mẫu nhập đơn bán đang dở đầu kỳ (mục 11.1, thiết kế GĐ 2 mục 9 và 20): chỉ phần chưa giao, mỗi dòng tệp một dòng đơn, các dòng cùng số đơn
 * của sổ cũ thành một đơn nháp ở ngày chuyển đổi. Đơn không sinh bút toán, không kiểm hạn mức công nợ, giữ hàng khi duyệt như thường; người khác người tải tệp duyệt.
 */
@Component
class OpeningSalesOrderImportTarget implements ImportTarget {

    private static final int LINES_PER_ORDER = 200;

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("order_no", true, "Số đơn ở sổ cũ; các dòng cùng số là một đơn", "DH-0125"),
            new ImportColumn(
                    "conversion_date",
                    true,
                    "Ngày chuyển đổi yyyy-mm-dd: ngày đầu tháng, giống nhau ở mọi dòng; là ngày của đơn trên hệ thống",
                    "2026-01-01"),
            new ImportColumn("customer_code", true, "Mã khách hàng đã duyệt, đang dùng", "KH-001"),
            new ImportColumn("warehouse_code", true, "Mã kho xuất", "KHO-01"),
            new ImportColumn("org_unit_code", false, "Mã đơn vị bán hàng; trống thì lấy đơn vị của kho", ""),
            new ImportColumn("delivery_date", false, "Ngày giao dự kiến yyyy-mm-dd, không trước ngày chuyển đổi", ""),
            new ImportColumn("item_code", true, "Mã mặt hàng lưu kho", "VT-001"),
            new ImportColumn("uom_code", true, "Mã đơn vị tính của số lượng và đơn giá", "CAI"),
            new ImportColumn("quantity", true, "Số lượng còn chưa giao", "20"),
            new ImportColumn("unit_price", true, "Đơn giá trước thuế, tối đa bốn chữ số lẻ", "150000"),
            new ImportColumn("discount_percent", false, "Chiết khấu phần trăm (0–100), trống là 0", "5"));

    /** Trường của dòng đơn trong lỗi của phần tính dòng, theo cột của tệp. */
    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "itemId", "item_code",
            "uomId", "uom_code",
            "quantity", "quantity",
            "unitPrice", "unit_price",
            "discountPercent", "discount_percent");

    private final SalesOrderService service;
    private final SalesOrderRepository orders;
    private final SalesLinePricing pricing;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final DataScopes scopes;

    OpeningSalesOrderImportTarget(
            SalesOrderService service,
            SalesOrderRepository orders,
            SalesLinePricing pricing,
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
    private record Head(
            String ref,
            LocalDate date,
            UUID partner,
            UUID warehouse,
            UUID unit,
            @Nullable LocalDate delivery) {}

    private record Row(Head head, SalesLinePricing.LineInput line) {}

    @Override
    public String kind() {
        return "OPENING_SALES_ORDER";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: đơn bán đang dở";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('sales.order:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('sales.order:create')")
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
    @PreAuthorize("hasAuthority('sales.order:create')")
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
                    new SalesOrderService.OrderContent(
                            head.unit(),
                            head.date(),
                            head.partner(),
                            head.warehouse(),
                            head.delivery(),
                            "Đơn bán đang dở đầu kỳ, số cũ " + head.ref(),
                            order.stream().map(Row::line).toList()),
                    head.ref());
        }
    }

    private static String key(String ref) {
        return ref.toLowerCase(Locale.ROOT);
    }

    /** Kiểm dòng của một lần nạp; giữ trạng thái giữa các dòng (ngày chung, phần đầu của từng đơn, dòng trùng, bộ nhớ đệm tra mã). */
    private final class Parser {

        private final CodeLookup<UUID> partners = new CodeLookup<>("khách hàng", masterData::customerIdByCode);
        private final CodeLookup<WarehouseInfo> warehouses = new CodeLookup<>(
                "kho", code -> masterData.warehouseIdByCode(code).flatMap(masterData::warehouse));
        private final CodeLookup<UUID> units = new CodeLookup<>("đơn vị", orgUnits::idByCode);
        private final CodeLookup<UUID> items = new CodeLookup<>("mặt hàng", masterData::itemIdByCode);
        private final CodeLookup<UUID> uoms = new CodeLookup<>("đơn vị tính", masterData::uomIdByCode);
        private final Map<String, Boolean> loaded = new HashMap<>();
        private final Map<String, Head> heads = new HashMap<>();
        private final Map<String, Integer> lineCounts = new HashMap<>();
        private final SeenKeys seen = new SeenKeys();
        private final DataScope writable = scopes.of(SalesOrderService.CREATE);
        private @Nullable LocalDate date;

        @Nullable
        Row parse(ImportRowReader row) {
            String ref = row.text("order_no", 50);
            LocalDate day = row.date("conversion_date", true);
            String partnerCode = row.text("customer_code", 50);
            String warehouseCode = row.text("warehouse_code", 50);
            String unitCode = row.optionalText("org_unit_code", 50);
            LocalDate delivery = row.date("delivery_date", false);
            String itemCode = row.text("item_code", 50);
            String uomCode = row.text("uom_code", 50);
            BigDecimal quantity = row.quantity("quantity");
            BigDecimal unitPrice = row.unitPrice("unit_price");
            BigDecimal discount =
                    row.decimal("discount_percent", false, 4, "phải là phần trăm từ 0 đến 100, tối đa bốn chữ số lẻ");
            if (day != null) {
                checkDate(row, day);
            }
            if (delivery != null && day != null && delivery.isBefore(day)) {
                row.issue("delivery_date", "không trước ngày chuyển đổi (đơn đã trễ hẹn thì để trống)");
            }
            if (ref != null && loaded.computeIfAbsent(key(ref), k -> orders.existsByOpeningRef(ref))) {
                row.issue("order_no", "đơn này đã nạp: xóa bản nháp trước khi nạp lại");
            }
            UUID partner = partnerCode == null ? null : partners.find(partnerCode, row, "customer_code");
            if (partner != null && !masterData.customerUsable(partner)) {
                row.issue("customer_code", "khách hàng chưa duyệt hoặc đã ngừng dùng");
            }
            WarehouseInfo warehouse =
                    warehouseCode == null ? null : warehouses.find(warehouseCode, row, "warehouse_code");
            if (warehouse != null && !warehouse.active()) {
                row.issue("warehouse_code", "kho đã ngừng dùng");
            }
            UUID unit = unitCode == null
                    ? (warehouse == null ? null : warehouse.orgUnitId())
                    : units.find(unitCode, row, "org_unit_code");
            if (unit != null && !orgUnits.existsActive(unit)) {
                row.issue("org_unit_code", "đơn vị đã ngừng dùng");
            } else if (unit != null && !writable.contains(unit)) {
                row.issue("org_unit_code", "đơn vị của đơn ngoài phạm vi quyền lập đơn bán của bạn");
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
            SalesLinePricing.LineInput line = new SalesLinePricing.LineInput(item, uom, quantity, unitPrice, discount);
            List<FieldViolation> violations = new ArrayList<>();
            pricing.compute(partner, day, List.of(line), violations);
            for (FieldViolation violation : violations) {
                String field = violation.field().substring(violation.field().indexOf('.') + 1);
                row.issue(COLUMN_OF_FIELD.getOrDefault(field, "item_code"), violation.message());
            }
            Head head = new Head(ref, day, partner, warehouse.id(), unit, delivery);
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
        private void checkOrder(ImportRowReader row, Head head, SalesLinePricing.LineInput line) {
            String order = key(head.ref());
            Head first = heads.putIfAbsent(order, head);
            if (first != null) {
                String differs = "phải giống các dòng trước của đơn " + head.ref();
                if (!first.partner().equals(head.partner())) {
                    row.issue("customer_code", differs);
                }
                if (!first.warehouse().equals(head.warehouse())) {
                    row.issue("warehouse_code", differs);
                }
                if (!first.unit().equals(head.unit())) {
                    row.issue("org_unit_code", differs);
                }
                if (!Objects.equals(first.delivery(), head.delivery())) {
                    row.issue("delivery_date", differs);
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
