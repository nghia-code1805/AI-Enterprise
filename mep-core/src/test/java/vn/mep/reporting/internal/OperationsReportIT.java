package vn.mep.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;

/**
 * Báo cáo tồn kho, sản xuất, dòng tiền và trang tổng quan qua REST: các trường hợp mà dữ liệu cổng không có (quỹ dùng chung số hiệu, chuyển
 * tiền lẫn chi phí, số dư đầu kỳ, giờ máy, hàng chậm luân chuyển), phạm vi, quyền và tệp Excel. Số khớp với số tính tay của từng giai đoạn
 * được so ở {@code Gd2GateIT}, {@code Gd3GateIT}, {@code FinancialStatementIT}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class OperationsReportIT {

    private static final String COST = "inventory.cost:read";
    private static final String INVENTORY = "reporting.inventory:read";
    private static final String PRODUCTION = "reporting.production:read";
    private static final String CASH = "reporting.cash:read";
    private static final String QUARTER = "from=2027-01-01&to=2027-03-31";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    MutableClock clock;

    private UUID tenant;
    private UUID company;
    private UUID branch;
    private UUID main;
    private UUID shop;
    private UUID pump;
    private UUID valve;

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2027-04-10T03:00:00Z"));
        tenant = TenantFixtures.newTenant();
        RawRows.write(tenant, rows -> {
            company = rows.insert(
                    "md.org_unit", "code", "CT", "name", "Công ty", "unit_type", "LEGAL_ENTITY", "status", "ACTIVE");
            branch = rows.insert(
                    "md.org_unit",
                    "code",
                    "CN",
                    "name",
                    "Chi nhánh",
                    "unit_type",
                    "BRANCH",
                    "parent_id",
                    company,
                    "status",
                    "ACTIVE");
            UUID uom = rows.insert("md.uom", "code", "CAI", "status", "ACTIVE");
            pump = item(rows, "BOM", "MERCHANDISE", uom);
            valve = item(rows, "VAN", "FINISHED_GOOD", uom);
            main = warehouse(rows, "K1", company);
            shop = warehouse(rows, "K2", branch);
        });
    }

    // ---- tồn kho

    /**
     * BOM: nhập 100 (05/01), chuyển 30 sang K2 (10/01), xuất K1 40 (10/02) rồi đảo ngay (12/02), xuất K2 20 (15/03), hàng trả lại 5 về K2
     * (20/03). Còn K1 70, K2 15.
     */
    private void movePumps() {
        RawRows.write(tenant, rows -> {
            move(rows, "RECEIPT", "PURCHASE", main, null, "2027-01-05", pump, "100", null);
            move(rows, "TRANSFER", "TRANSFER", main, shop, "2027-01-10", pump, "30", null);
            UUID issue = move(rows, "ISSUE", "SALES", main, null, "2027-02-10", pump, "40", null);
            move(rows, "ISSUE", "SALES", main, null, "2027-02-12", pump, "40", issue);
            move(rows, "ISSUE", "SALES", shop, null, "2027-03-15", pump, "20", null);
            move(rows, "RECEIPT", "SALES_RETURN", shop, null, "2027-03-20", pump, "5", null);
            balance(rows, pump, main, "70");
            balance(rows, pump, shop, "15");
        });
    }

    @Test
    void turnoverCountsSalesAndReturnsButNotTransfersOrReversedIssues() throws Exception {
        movePumps();
        String uri = "inventory-turnover?fromMonth=2027-01-15&toMonth=2027-03-02&groupBy=";

        // Mốc: 0, 100, 100, 85 → bình quân 71,25; xuất 20 − 5 = 15.
        assertThat(rows(
                        report(uri + "ITEM", grants(INVENTORY, COST)),
                        "openingValue",
                        "closingValue",
                        "averageValue",
                        "issuedValue"))
                .containsExactly("BOM 0 85 71 15");
        // K1: 0, 70, 70, 70 (xuất rồi đảo trong tháng 2); K2: 0, 30, 30, 15.
        JsonNode byWarehouse = report(uri + "WAREHOUSE", grants(INVENTORY, COST));
        assertThat(rows(byWarehouse, "closingValue", "averageValue", "issuedValue", "turnover", "daysOnHand"))
                .containsExactly("K1 70 53 0 0 -", "K2 15 19 15 0.8 112.5");
        assertThat(figures(byWarehouse.get("total"), "closingValue", "issuedValue", "turnover"))
                .isEqualTo("85 15 0.21");
        assertThat(rows(report(uri + "ITEM_TYPE", grants(INVENTORY, COST)), "issuedValue"))
                .containsExactly("MERCHANDISE 15");

        // Tháng đã qua: chỉ xét tới hết tháng 1.
        assertThat(rows(
                        report(
                                "inventory-turnover?fromMonth=2027-01-01&toMonth=2027-01-31&groupBy=ITEM",
                                grants(INVENTORY, COST)),
                        "openingValue",
                        "closingValue",
                        "issuedValue"))
                .containsExactly("BOM 0 100 0");
    }

    /** Chênh lệch giá thành của hàng đã xuất biết mặt hàng nhưng không biết kho; phiếu đảo trừ lại. */
    @Test
    void costingVariancesOfIssuedGoodsAreIssuedValueWithoutAWarehouse() throws Exception {
        movePumps();
        RawRows.write(tenant, rows -> {
            UUID first = costing(rows, "2027-01-31", null);
            variance(rows, first, "COGS", "6");
            variance(rows, first, "STOCK", "9");
            variance(rows, costing(rows, "2027-01-31", first), "COGS", "6");
            variance(rows, costing(rows, "2027-01-31", null), "COGS", "4");
            rows.insert(
                    "acc.costing_run_late_variance",
                    "entry_date",
                    "2027-02-08",
                    "item_id",
                    pump,
                    "target",
                    "COGS",
                    "amount",
                    3);
        });

        assertThat(rows(
                        report(
                                "inventory-turnover?fromMonth=2027-01-01&toMonth=2027-03-01&groupBy=WAREHOUSE",
                                grants(INVENTORY, COST)),
                        "issuedValue"))
                .containsExactly("K1 0", "K2 15", "- 7");
    }

    @Test
    void slowMovingStockIgnoresTransfersAndReversedIssues() throws Exception {
        movePumps();
        RawRows.write(tenant, rows -> {
            move(rows, "RECEIPT", "PURCHASE", main, null, "2027-04-01", valve, "7", null);
            balance(rows, valve, main, "7");
        });

        // BOM xuất lần cuối 15/03, cách 10/04 đúng 26 ngày; VAN chưa xuất lần nào.
        assertThat(rows(
                        report("slow-moving-stock?days=27", grants(INVENTORY, COST)),
                        "quantity",
                        "value",
                        "lastIssuedOn",
                        "lastReceivedOn"))
                .containsExactly("VAN 7 7 - 2027-04-01");
        JsonNode all = report("slow-moving-stock?days=26", grants(INVENTORY, COST));
        assertThat(rows(all, "quantity", "value", "lastIssuedOn")).containsExactly("VAN 7 7 -", "BOM 85 85 2027-03-15");
        assertThat(figures(all, "totalValue")).isEqualTo("92");

        // Chỉ xem kho của công ty: lần xuất ở K1 đã bị đảo nên BOM ở đó chưa từng xuất.
        Set<PermissionGrant> branchOnly = Set.of(new PermissionGrant(INVENTORY, branch));
        assertThat(rows(report("slow-moving-stock?days=26", branchOnly), "quantity", "value", "lastIssuedOn"))
                .as("người không được xem giá vốn")
                .containsExactly("BOM 15 - 2027-03-15");

        for (String days : List.of("0", "3651")) {
            assertRefused(call("slow-moving-stock?days=" + days, grants(INVENTORY)), 400, "MEP-API-VALIDATION");
        }
    }

    @Test
    void turnoverRatiosStayVisibleWhenTheValuesAreHidden() throws Exception {
        movePumps();
        JsonNode hidden =
                report("inventory-turnover?fromMonth=2027-01-01&toMonth=2027-03-01&groupBy=ITEM", grants(INVENTORY));

        assertThat(hidden.get("costVisible").asBoolean()).isFalse();
        assertThat(rows(hidden, "openingValue", "closingValue", "averageValue", "issuedValue", "turnover"))
                .containsExactly("BOM - - - - 0.21");
    }

    // ---- sản xuất

    /** Ví dụ riêng ở mục 4 của docs/phases/gd5/data/README.md, cộng một phiếu bị đảo không được để lại gì. */
    @Test
    void equipmentEfficiencyUsesStandardHoursOfEverythingMadeAndReversalsCancel() throws Exception {
        RawRows.write(tenant, rows -> {
            UUID center = rows.insert(
                    "mfg.work_center", "code", "M1", "name", "Máy tiện", "org_unit_id", branch, "status", "ACTIVE");
            UUID order = rows.insert(
                    "mfg.production_order",
                    "status",
                    "APPROVED",
                    "org_unit_id",
                    branch,
                    "item_id",
                    valve,
                    "start_date",
                    "2027-01-01",
                    "due_date",
                    "2027-02-01",
                    "quantity",
                    100);
            UUID operation = rows.insert(
                    "mfg.production_order_operation",
                    "production_order_id",
                    order,
                    "op_no",
                    10,
                    "name",
                    "Tiện",
                    "work_center_id",
                    center,
                    "machine_hours",
                    "0.1");
            output(rows, order, operation, "2027-01-10", null, "90", "10", "12.5");
            UUID wrong = output(rows, order, operation, "2027-01-11", null, "50", "50", "1");
            output(rows, order, operation, "2027-01-11", wrong, "50", "50", "1");
        });

        JsonNode report = report("equipment-efficiency?" + QUARTER, grants(PRODUCTION));
        assertThat(rows(
                        report,
                        "standardMachineHours",
                        "reportedMachineHours",
                        "performancePercent",
                        "goodQuantity",
                        "rejectedQuantity",
                        "qualityPercent"))
                .containsExactly("M1 10 12.5 80 90 10 90");
        assertThat(report.get("notes").toString())
                .contains("Có 1 trung tâm chưa chốt đủ giờ kế hoạch của kỳ nên chưa có OEE");

        JsonNode scrap = report("scrap?groupBy=OPERATION&" + QUARTER, grants(PRODUCTION));
        assertThat(rows(scrap, "goodQuantity", "rejectedQuantity", "scrapPercent"))
                .containsExactly("VAN 90 10 10");
        assertThat(scrap.get("rows").get("items").get(0).get("name").asString()).isEqualTo("Tên VAN – Tiện");

        // Lệnh quá ngày kết thúc 01/02, hôm nay 10/04; tháng 4 chưa báo công đoạn nào.
        assertThat(figures(
                        report("overview", grants(PRODUCTION)).get("production"),
                        "openOrders",
                        "overdueOrders",
                        "scrapPercentThisMonth"))
                .isEqualTo("1 1 -");
        assertThat(rows(
                        report("scrap?groupBy=ITEM&" + QUARTER, Set.of(new PermissionGrant(PRODUCTION, company))),
                        "goodQuantity"))
                .as("công ty gồm cả chi nhánh cấp dưới")
                .containsExactly("VAN 90");
    }

    @Test
    void laborCostIsHiddenWithoutTheCostPermissionButTheQuantityIsNot() throws Exception {
        RawRows.write(tenant, rows -> {
            UUID run = costing(rows, "2027-01-31", null);
            rows.insert(
                    "acc.cost_sheet",
                    "costing_run_id",
                    run,
                    "workshop_id",
                    branch,
                    "item_id",
                    valve,
                    "labor_cost",
                    1000,
                    "received_quantity",
                    3,
                    "total_cost",
                    0,
                    "provisional_amount",
                    0,
                    "variance_amount",
                    0);
        });
        String uri = "labor-cost?fromMonth=2027-01-01&toMonth=2027-01-01";

        assertThat(rows(report(uri, grants(PRODUCTION, COST)), "receivedQuantity", "laborCost", "costPerUnit"))
                .containsExactly("VAN 3 1000 333");
        JsonNode hidden = report(uri, grants(PRODUCTION));
        assertThat(rows(hidden, "receivedQuantity", "laborCost", "costPerUnit")).containsExactly("VAN 3 - -");
        assertThat(hidden.get("totalLaborCost").isNull()).isTrue();
        assertThat(hidden.get("notes")).hasSize(2);
    }

    // ---- tiền

    /**
     * Quỹ Q1 dùng riêng 1111; ngân hàng B1, B2 dùng chung 1121. Số dư đầu kỳ ngày 01/01 là 1111 100, 1121 1.000.
     */
    private Map<String, UUID> moveCash() {
        UUID till = Ids.newId();
        UUID bank1 = Ids.newId();
        UUID bank2 = Ids.newId();
        RawRows.write(tenant, rows -> {
            cashAccount(rows, till, "Q1", "CASH", "1111");
            cashAccount(rows, bank1, "B1", "BANK", "1121");
            cashAccount(rows, bank2, "B2", "BANK", "1121");
            entry(rows, "OPENING", "OPENING_BALANCE", Ids.newId(), "2027-01-01", "1111 100", "1121 1000", "4111 -1100");
            UUID receipt = rows.insert(
                    "fin.receipt",
                    "customer_id",
                    Ids.newId(),
                    "cash_account_id",
                    bank1,
                    "amount",
                    300,
                    "status",
                    "POSTED",
                    "org_unit_id",
                    company);
            entry(rows, "EVENT", "RECEIPT", receipt, "2027-01-10", "1121 300", "131 -300");
            UUID payment = rows.insert(
                    "fin.payment",
                    "cash_account_id",
                    bank2,
                    "amount",
                    50,
                    "status",
                    "POSTED",
                    "org_unit_id",
                    company,
                    "supplier_id",
                    Ids.newId());
            entry(rows, "EVENT", "PAYMENT", payment, "2027-02-10", "331 50", "1121 -50");
            // Rút 200 về quỹ, mất 2 tiền phí: 200 là chuyển nội bộ, 2 là chi.
            entry(rows, "MANUAL", "JOURNAL_VOUCHER", Ids.newId(), "2027-02-20", "1111 200", "6427 2", "1121 -202");
        });
        return Map.of("till", till, "bank1", bank1, "bank2", bank2);
    }

    private static final String[] FLOW = {"opening", "receipts", "payments", "internalIn", "internalOut", "closing"};

    @Test
    void cashFlowKeepsTransfersApartAndTheOpeningBalanceOutOfTheReceipts() throws Exception {
        moveCash();

        JsonNode monthly = report("cash-flow?groupBy=MONTH&" + QUARTER, grants(CASH));
        assertThat(rows(monthly, FLOW))
                .containsExactly("2027-01 1100 300 0 0 0 1400", "2027-02 1400 0 52 200 200 1348");
        assertThat(figures(monthly.get("total"), FLOW)).isEqualTo("1100 300 52 200 200 1348");

        JsonNode daily = report("cash-flow?groupBy=DAY&from=2027-02-01&to=2027-02-28", grants(CASH));
        assertThat(rows(daily, FLOW))
                .containsExactly("2027-02-10 1400 0 50 0 0 1350", "2027-02-20 1350 0 2 200 200 1348");

        // Khoảng không có phát sinh vẫn giữ số dư.
        JsonNode quiet = report("cash-flow?groupBy=DAY&from=2027-03-01&to=2027-03-31", grants(CASH));
        assertThat(rows(quiet, FLOW)).isEmpty();
        assertThat(figures(quiet.get("total"), FLOW)).isEqualTo("1348 0 0 0 0 1348");
    }

    @Test
    void cashFlowByFundLeavesEntriesOfASharedAccountCodeUnallocated() throws Exception {
        moveCash();

        JsonNode byFund = report("cash-flow?groupBy=CASH_ACCOUNT&" + QUARTER, grants(CASH));
        assertThat(rows(byFund, FLOW))
                .containsExactly(
                        "B1 0 300 0 0 0 300", "B2 0 0 50 0 0 -50", "Q1 100 0 0 200 0 300", "1121 1000 0 2 0 200 798");
        assertThat(byFund.get("rows").get("items").get(3).get("name").asString())
                .isEqualTo("Chưa phân bổ");
        assertThat(figures(byFund.get("total"), FLOW)).isEqualTo("1100 300 52 200 200 1348");
    }

    @Test
    void forecastBucketsByDueDateAndKeepsAdvancesApart() throws Exception {
        RawRows.write(tenant, rows -> {
            openItem(rows, "131", "DEBIT", "2027-04-09", 1);
            openItem(rows, "131", "DEBIT", "2027-04-10", 2);
            openItem(rows, "131", "DEBIT", "2027-04-17", 4);
            openItem(rows, "331", "CREDIT", "2027-04-18", 8);
            openItem(rows, "331", "CREDIT", "2027-05-10", 16);
            openItem(rows, "331", "CREDIT", "2027-05-11", 32);
            openItem(rows, "131", "DEBIT", null, 64);
            openItem(rows, "131", "CREDIT", null, 128);
            openItem(rows, "331", "DEBIT", null, 256);
        });

        JsonNode forecast = report("cash-forecast", grants(CASH));
        List<String> lines = new ArrayList<>();
        for (JsonNode line : forecast.get("lines")) {
            lines.add(line.get("bucket").asString() + " " + figures(line, "receivable", "payable"));
        }
        assertThat(lines)
                .containsExactly(
                        "OVERDUE 1 0", "WITHIN_7_DAYS 6 0", "WITHIN_30_DAYS 0 24", "LATER 0 32", "NO_DUE_DATE 64 0");
        assertThat(figures(forecast, "totalReceivable", "totalPayable", "customerAdvances", "supplierAdvances"))
                .isEqualTo("71 56 128 256");
        assertThat(forecast.get("notes").get(0).asString()).contains("lương, bảo hiểm và thuế");
        assertThat(figures(
                        report("overview", grants(CASH)).get("cash"),
                        "cashBalance",
                        "overdueReceivable",
                        "overduePayable"))
                .isEqualTo("0 1 0");
    }

    // ---- quyền, tổng quan, tệp

    @Test
    void theOverviewShowsOnlyTheGroupsTheViewerMaySee() throws Exception {
        movePumps();
        JsonNode overview = report("overview", grants(INVENTORY));
        assertThat(overview.get("sales").isNull()).isTrue();
        assertThat(overview.get("production").isNull()).isTrue();
        assertThat(overview.get("cash").isNull()).isTrue();
        assertThat(figures(overview.get("inventory"), "stockValue", "slowMovingItems"))
                .isEqualTo("- 0");

        // Quyền ở chi nhánh chỉ thấy tồn của chi nhánh.
        Set<PermissionGrant> branchOnly =
                Set.of(new PermissionGrant(INVENTORY, branch), new PermissionGrant(COST, branch));
        assertThat(figures(report("overview", branchOnly).get("inventory"), "stockValue"))
                .isEqualTo("15");

        assertRefused(call("overview", grants(COST)), 403, "MEP-API-FORBIDDEN");
    }

    @Test
    void readingDoesNotAllowExportingAndEveryExportOpens() throws Exception {
        movePumps();
        moveCash();
        Map<String, String> exports = Map.of(
                "inventory-turnover/export?fromMonth=2027-01-01&toMonth=2027-03-01&groupBy=ITEM",
                "Vòng quay tồn kho",
                "slow-moving-stock/export?days=10",
                "Hàng chậm luân chuyển",
                "scrap/export?groupBy=ITEM&" + QUARTER,
                "Tỷ lệ phế phẩm",
                "labor-cost/export?fromMonth=2027-01-01&toMonth=2027-03-01",
                "Chi phí nhân công trên một sản phẩm",
                "equipment-efficiency/export?" + QUARTER,
                "Hiệu suất thiết bị",
                "maintenance/export?" + QUARTER,
                "Bảo trì thiết bị",
                "cash-flow/export?groupBy=MONTH&" + QUARTER,
                "Dòng tiền",
                "cash-forecast/export",
                "Dự kiến thu, chi từ công nợ đang mở");
        Set<PermissionGrant> exporter =
                grants("reporting.inventory:export", "reporting.production:export", "reporting.cash:export");

        for (Map.Entry<String, String> export : exports.entrySet()) {
            assertRefused(call(export.getKey(), grants(INVENTORY, PRODUCTION, CASH)), 403, "MEP-API-FORBIDDEN");

            MvcResult file = call(export.getKey(), exporter);
            assertThat(file.getResponse().getStatus()).as(export.getKey()).isEqualTo(200);
            try (ReadableWorkbook workbook = new ReadableWorkbook(
                    new ByteArrayInputStream(file.getResponse().getContentAsByteArray()))) {
                List<Row> sheet = workbook.getFirstSheet().read();
                assertThat(sheet.get(0).getCellText(0)).isEqualTo(export.getValue());
                if (export.getKey().startsWith("inventory-turnover")) {
                    assertThat(sheet.get(sheet.size() - 1).getCellText(5)).isEqualTo("Không có quyền xem");
                }
            }
        }
        assertRefused(call("cash-flow?groupBy=DAY&" + QUARTER, grants(INVENTORY)), 403, "MEP-API-FORBIDDEN");
        assertRefused(call("scrap?groupBy=ITEM&" + QUARTER, grants(CASH)), 403, "MEP-API-FORBIDDEN");
    }

    // ---- dựng dữ liệu; đơn giá luôn là 1 nên giá trị bằng số lượng

    private static UUID item(RawRows rows, String code, String type, UUID uom) {
        return rows.insert(
                "md.item",
                "code",
                code,
                "name",
                "Tên " + code,
                "item_type",
                type,
                "accounting_group",
                type.equals("FINISHED_GOOD") ? "FINISHED_GOODS" : type,
                "base_uom_id",
                uom,
                "tracking",
                "NONE",
                "status",
                "ACTIVE");
    }

    private static UUID warehouse(RawRows rows, String code, UUID unit) {
        return rows.insert(
                "md.warehouse",
                "code",
                code,
                "name",
                "Kho " + code,
                "warehouse_type",
                "STANDARD",
                "org_unit_id",
                unit,
                "status",
                "ACTIVE");
    }

    private static UUID move(
            RawRows rows,
            String direction,
            String type,
            UUID from,
            UUID to,
            String day,
            UUID item,
            String quantity,
            UUID reversalOf) {
        UUID move = rows.insert(
                "inv.stock_move",
                "direction",
                direction,
                "move_type",
                type,
                "warehouse_id",
                from,
                "to_warehouse_id",
                to,
                "doc_date",
                day,
                "status",
                "POSTED",
                "reversal_of_id",
                reversalOf,
                "source_doc_type",
                type.equals("TRANSFER") ? null : "TEST",
                "source_doc_id",
                type.equals("TRANSFER") ? null : Ids.newId());
        rows.insert(
                "inv.stock_move_line",
                "stock_move_id",
                move,
                "item_id",
                item,
                "quantity",
                quantity,
                "base_quantity",
                quantity,
                "amount",
                quantity);
        return move;
    }

    private static void balance(RawRows rows, UUID item, UUID warehouse, String quantity) {
        rows.insert(
                "inv.stock_balance",
                "item_id",
                item,
                "warehouse_id",
                warehouse,
                "quantity",
                quantity,
                "value",
                quantity,
                "reserved_quantity",
                0);
    }

    private static UUID costing(RawRows rows, String day, UUID reversalOf) {
        return rows.insert(
                "acc.costing_run",
                "status",
                "POSTED",
                "doc_date",
                day,
                "period_year",
                2027,
                "period_month",
                1,
                "wip_method",
                "MATERIAL",
                "reversal_of_id",
                reversalOf);
    }

    private void variance(RawRows rows, UUID run, String target, String amount) {
        rows.insert(
                "acc.costing_run_variance",
                "costing_run_id",
                run,
                "line_no",
                target.equals("STOCK") ? 2 : 1,
                "item_id",
                pump,
                "target",
                target,
                "warehouse_id",
                target.equals("STOCK") ? main : null,
                "amount",
                amount);
    }

    private UUID output(
            RawRows rows,
            UUID order,
            UUID operation,
            String day,
            UUID reversalOf,
            String good,
            String rejected,
            String hours) {
        UUID report = rows.insert(
                "mfg.operation_report",
                "status",
                "POSTED",
                "doc_date",
                day,
                "org_unit_id",
                branch,
                "reversal_of_id",
                reversalOf);
        rows.insert(
                "mfg.operation_report_line",
                "operation_report_id",
                report,
                "production_order_id",
                order,
                "production_order_operation_id",
                operation,
                "good_quantity",
                good,
                "rejected_quantity",
                rejected,
                "machine_hours",
                hours);
        return report;
    }

    private void cashAccount(RawRows rows, UUID id, String code, String kind, String account) {
        rows.insert(
                "fin.cash_account",
                "id",
                id,
                "code",
                code,
                "name",
                "Quỹ " + code,
                "kind",
                kind,
                "ledger_account_code",
                account,
                "org_unit_id",
                company,
                "status",
                "ACTIVE");
    }

    /** @param lines {@code "<tài khoản> <số tiền>"}, dương là Nợ */
    private void entry(RawRows rows, String source, String docType, UUID docId, String day, String... lines) {
        UUID entry = rows.insert(
                "acc.journal_entry",
                "source_type",
                source,
                "source_doc_type",
                docType,
                "source_doc_id",
                docId,
                "entry_date",
                day,
                "org_unit_id",
                company,
                "source_event_id",
                source.equals("EVENT") ? Ids.newId() : null);
        int no = 1;
        for (String line : lines) {
            String[] parts = line.split(" ", -1);
            BigDecimal amount = new BigDecimal(parts[1]);
            rows.insert(
                    "acc.journal_line",
                    "journal_entry_id",
                    entry,
                    "line_no",
                    no++,
                    "account_code",
                    parts[0],
                    "system_code",
                    parts[0].substring(0, 3),
                    "debit",
                    amount.max(BigDecimal.ZERO),
                    "credit",
                    amount.negate().max(BigDecimal.ZERO));
        }
    }

    private void openItem(RawRows rows, String account, String side, String dueDate, int amount) {
        rows.insert(
                "acc.open_item",
                "system_code",
                account,
                "account_code",
                account,
                "partner_type",
                account.equals("131") ? "CUSTOMER" : "SUPPLIER",
                "side",
                side,
                "amount",
                amount,
                "open_amount",
                amount,
                "status",
                "OPEN",
                "due_date",
                dueDate,
                "org_unit_id",
                company);
    }

    // ---- gọi API

    private static List<String> rows(JsonNode report, String... fields) {
        List<String> rows = new ArrayList<>();
        for (JsonNode row : report.get("rows").get("items")) {
            rows.add(text(row, "code") + " " + figures(row.has("amounts") ? row.get("amounts") : row, fields));
        }
        return rows;
    }

    private static String figures(JsonNode node, String... fields) {
        return List.of(fields).stream().map(field -> text(node, field)).collect(Collectors.joining(" "));
    }

    /** Số bỏ số 0 thừa sau dấu phẩy; chữ và ngày giữ nguyên; trống là {@code "-"}. */
    private static String text(JsonNode node, String field) {
        if (node.get(field) == null || node.get(field).isNull()) {
            return "-";
        }
        String value = node.get(field).asString();
        if (!value.matches("-?\\d+\\.\\d+")) {
            return value;
        }
        BigDecimal number = new BigDecimal(value);
        return number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString();
    }

    private JsonNode report(String uri, Set<PermissionGrant> grants) throws Exception {
        MvcResult result = call(uri, grants);
        assertThat(result.getResponse().getStatus())
                .as("%s: %s", uri, result.getResponse().getContentAsString())
                .isEqualTo(200);
        return tree(result);
    }

    private void assertRefused(MvcResult result, int status, String code) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(tree(result).get("code").asString()).isEqualTo(code);
    }

    private JsonNode tree(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private MvcResult call(String uri, Set<PermissionGrant> grants) throws Exception {
        CurrentUser user = new CurrentUser(UUID.randomUUID(), tenant, "nguoi.xem", "Người xem", grants);
        return mvc.perform(get("/api/reports/" + uri).with(authentication(new MepAuthenticationToken(user))))
                .andReturn();
    }

    private static Set<PermissionGrant> grants(String... permissions) {
        return List.of(permissions).stream()
                .map(permission -> new PermissionGrant(permission, null))
                .collect(Collectors.toUnmodifiableSet());
    }
}
