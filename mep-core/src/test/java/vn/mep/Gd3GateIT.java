package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.MepWorkerIntegrationTest;

/**
 * Cổng GĐ 3: ba lệnh sản xuất và hai tháng giá thành của {@code docs/phases/gd3/data/README.md} (31 nghiệp vụ, mục 1–8), chạy một lần
 * theo bình quân di động và một lần theo FIFO, rồi đảo giá thành tháng 2 và chốt lại. Người lập và người duyệt khác nhau, mang quyền
 * của vai trò mẫu. Số mong đợi tính tay ở tài liệu, không lấy từ chương trình.
 */
@MepWorkerIntegrationTest
class Gd3GateIT extends GateScenario {

    private static final String ORDERS = "/api/production-orders";
    private static final String REPORTS = "/api/operation-reports";
    private static final String COSTING = "/api/costing-runs";

    /** Mục 6: số dư sổ cái cuối tháng 2. */
    private static final Map<String, String> BALANCES = Map.ofEntries(
            Map.entry("112", "490800000"),
            Map.entry("131:KH1", "59400000"),
            Map.entry("1331", "10770000"),
            Map.entry("152", "20900000"),
            Map.entry("154", "5000000"),
            Map.entry("155", "79500000"),
            Map.entry("331:NCC1", "-118470000"),
            Map.entry("33311", "-5400000"),
            Map.entry("334", "-32500000"),
            Map.entry("41111", "-500000000"),
            Map.entry("511", "-54000000"),
            Map.entry("632", "44000000"));

    private final Map<UUID, String> names = new HashMap<>();
    private final Map<String, UUID> items = new HashMap<>();

    private UUID factory;
    private UUID shop1;
    private UUID shop2;
    private UUID materials;
    private UUID finished;
    private UUID selling;
    private UUID supplier;
    private UUID customer;
    private UUID piece;
    private UUID worker1;
    private UUID worker2;

    @Test
    void twoMonthsAreCostedWithMovingAverageCost() throws Exception {
        runTwoMonths("MOVING_AVERAGE");
    }

    @Test
    void twoMonthsAreCostedWithFifoCost() throws Exception {
        runTwoMonths("FIFO");
        assertThat(layers("G01", finished)).containsExactly("200 32000000", "50 7526786");
    }

    private void runTwoMonths(String method) throws Exception {
        // Trước khi đặt đồng hồ sang 2027 (xem Gd2GateIT).
        registerCompany("gd3", "Công ty mẫu GĐ 3");
        on("2027-01-02");
        setUpCompany(method);

        // 1. Góp vốn.
        voucher("2027-01-02", "Góp vốn", org, line("112", "500000000", null), line("41111", "-500000000", null));

        // 2. Mua vật tư, hóa đơn cùng giá.
        on("2027-01-03");
        buyMaterials();

        // 3, 4. Lệnh L1, L2.
        on("2027-01-04");
        UUID l1 = create(Who.FOREMAN, ORDERS, order(shop1, "2027-01-04", "G01", "600", finished));
        submit(Who.FOREMAN, ORDERS, l1);
        assertRefused(
                callAs(Who.FOREMAN, approval(Who.FOREMAN, ORDERS, l1), "manufacturing.order:approve"),
                "MEP-PLT-SELF-APPROVAL");
        approve(Who.DIRECTOR, ORDERS, l1, "APPROVED");
        names.put(l1, "L1");
        assertReserved("GO", "2400");
        assertReserved("OC", "600");
        assertReserved("SON", "60");
        UUID l2 = productionOrder("L2", shop2, "2027-01-04", "KG01", "100", materials);

        // 5, 6. Xuất NVL.
        on("2027-01-05");
        UUID issue1 = move(l1, "PRODUCTION_ISSUE", "2027-01-05", "GO 2400", "OC 600", "SON 60");
        assertReserved("OC", "0");
        assertReserved("SON", "0");
        assertReserved("GO", "1000");
        UUID issue2 = move(l2, "PRODUCTION_ISSUE", "2027-01-05", "GO 1000");
        assertReserved("GO", "0");

        // 7. Xuất vượt định mức: Giám đốc rồi Thủ kho.
        on("2027-01-07");
        UUID over = submitted(
                Who.FOREMAN, MOVES, MOVES + "/from-source", source(l2, "PRODUCTION_ISSUE", "2027-01-07", "GO 40"));
        approve(Who.DIRECTOR, MOVES, over, "PENDING_APPROVAL");
        approve(Who.KEEPER, MOVES, over, "POSTED");

        // 8. Trả NVL.
        on("2027-01-10");
        refused(
                Who.FOREMAN,
                Who.KEEPER,
                MOVES,
                MOVES + "/from-source",
                source(l2, "MATERIAL_RETURN", "2027-01-10", "GO 1041"),
                "MEP-INV-STOCK-MOVE-INVALID");
        UUID materialReturn = move(l2, "MATERIAL_RETURN", "2027-01-10", "GO 15");

        // 9–12. Phế liệu, báo công đoạn, nhập và đóng L2.
        on("2027-01-12");
        UUID scrap = move(l2, "PRODUCTION_SCRAP", "2027-01-12", "PL 50");
        refused(
                Who.FOREMAN,
                Who.KEEPER,
                MOVES,
                MOVES + "/from-source",
                source(l2, "PRODUCTION_RECEIPT", "2027-01-12", "KG01 100"),
                "MEP-MFG-RECEIPT-EXCEEDS-OUTPUT");
        report(shop2, "2027-01-12", work(l2, 1, worker2, "40", "100", "0"), work(l2, 2, worker2, "40", "100", "0"));
        UUID receipt2 = move(l2, "PRODUCTION_RECEIPT", "2027-01-12", "KG01 100");
        on("2027-01-13");
        close(l2, "2027-01-13", null);
        drain();
        assertEntry("STOCK_ISSUE", issue1, "621 60000000", "152 -60000000");
        assertEntry("STOCK_ISSUE", issue2, "621 20000000", "152 -20000000");
        assertEntry("STOCK_ISSUE", over, "621 800000", "152 -800000");
        assertEntry("STOCK_RECEIPT", materialReturn, "152 300000", "621 -300000");
        assertEntry("STOCK_RECEIPT", scrap, "152 500000", "154 -500000");
        assertThat(stockEntry(receipt2))
                .as("bán thành phẩm vào 154 không mang lệnh")
                .containsExactlyInAnyOrder("154 - 24000000", "154 L2 -24000000");

        // 13, 14. Lệnh L3 dùng khung của L2.
        UUID l3 = productionOrder("L3", shop2, "2027-01-13", "G02", "80", finished);
        on("2027-01-14");
        UUID issue3 = move(l3, "PRODUCTION_ISSUE", "2027-01-14", "KG01 80", "OC 80", "SON 40", "THUNG 80");
        drain();
        assertThat(stockEntry(issue3))
                .containsExactlyInAnyOrder("621 L3 26000000", "154 - -19200000", "152 - -6800000");

        // 15–17. Báo công đoạn, nhập, chuyển kho G01.
        on("2027-01-20");
        refused(
                Who.FOREMAN,
                Who.DIRECTOR,
                REPORTS,
                REPORTS,
                reportBody(
                        shop1,
                        "2027-01-20",
                        work(l1, 1, worker1, "240", "550", "50"),
                        work(l1, 2, worker1, "250", "551", "0")),
                "MEP-MFG-REPORT-EXCEEDS");
        report(shop1, "2027-01-20", work(l1, 1, worker1, "240", "550", "50"), work(l1, 2, worker1, "250", "500", "0"));
        UUID receipt1 = move(l1, "PRODUCTION_RECEIPT", "2027-01-20", "G01 500");
        drain();
        assertEntry("STOCK_RECEIPT", receipt1, "155 77500000", "154 -77500000");
        on("2027-01-21");
        UUID transfer = submitted(
                Who.KEEPER,
                MOVES,
                body(
                        "moveType",
                        "TRANSFER",
                        "docDate",
                        "2027-01-21",
                        "warehouseId",
                        finished,
                        "toWarehouseId",
                        selling,
                        "lines",
                        List.of(body("itemId", items.get("G01"), "uomId", piece, "quantity", "300"))));
        approve(Who.KEEPER_2, MOVES, transfer, "POSTED");
        drain();
        assertEntry("STOCK_TRANSFER", transfer);
        assertStock(items.get("G01"), selling, "300", "0", "300", "46500000");

        // 18. Bán và phát hành hóa đơn.
        on("2027-01-25");
        UUID delivery1 = sell("2027-01-25", "200");
        drain();
        assertEntry("STOCK_ISSUE", delivery1, "632 31000000", "155 -31000000");
        UUID invoice1 = invoice("2027-01-25", Map.of(delivery1, "200"));
        issue("SALES_INVOICE", invoice1, "00000001", "2027-01-25");
        assertEntry("SALES_INVOICE", invoice1, "131:KH1 44000000", "511 -40000000", "33311 -4000000");

        // 19, 20. Báo công đoạn và nhập G02 với giá tạm tự tính; sự kiện để lại chưa hạch toán tới bước 24.
        on("2027-01-28");
        report(shop2, "2027-01-28", work(l3, 1, worker2, "60", "80", "0"), work(l3, 2, worker2, "56", "60", "0"));
        UUID receipt3 = move(l3, "PRODUCTION_RECEIPT", "2027-01-28", "G02 60");
        assertStock(items.get("G02"), finished, "60", "0", "60", "22740000");

        // 21, 22. Chi phí nhân công và chi phí chung.
        on("2027-01-31");
        refused(
                Who.ACCOUNTANT,
                Who.CHIEF,
                VOUCHERS,
                VOUCHERS,
                voucherBody(
                        "2027-01-31", "621 thiếu lệnh", shop1, line("621", "1000", shop1), line("334", "-1000", null)),
                "MEP-ACC-PRODUCTION-ORDER-INVALID");
        voucher(
                "2027-01-31",
                "Lương tháng 1",
                org,
                line("622", "15000000", shop1),
                line("622", "7000000", shop2),
                line("6271", "5000000", shop1),
                line("6271", "2900000", shop2),
                line("334", "-29900000", null));
        voucher(
                "2027-01-31",
                "Chi phí chung tháng 1",
                org,
                line("6277", "7000000", factory),
                line("6278", "800000", shop1),
                line("112", "-7800000", null));

        // 23. Giao hàng sau cuối tháng, trước khi chốt.
        on("2027-02-05");
        UUID delivery2 = sell("2027-02-05", "60");

        // 24. Giá thành tháng 1.
        on("2027-02-08");
        Map<String, Object> january = costing(1);
        january.put(
                "exclusions",
                List.of(body(
                        "orgUnitId", shop1, "accountCode", "6278", "amount", "800000", "reason", "Dừng máy vượt mức")));
        january.put(
                "wipOverrides",
                List.of(body("productionOrderId", l1, "materialAmount", "5000000", "reason", "Theo biên bản kiểm kê")));
        MvcResult waiting = call(Who.ACCOUNTANT, postJson(COSTING, text(january)));
        assertRefused(waiting, "MEP-ACC-COSTING-INVALID");
        assertThat(content(waiting)).as("còn sự kiện chưa hạch toán").contains("đang chờ");
        drain();
        assertEntry("STOCK_RECEIPT", receipt3, "155 22740000", "154 -22740000");
        assertEntry("STOCK_ISSUE", delivery2, "632 9300000", "155 -9300000");
        assertReconciled("2027-01-31", "20900000", "4800000", "69240000", null);

        UUID run1 = submitted(Who.ACCOUNTANT, COSTING, january);
        assertSheets(run1, "L2 25000000 250000 0", "L1 80000000 160000 5000000", "L3 27000000 450000 6700000");
        assertAllocations(run1);
        approve(Who.CHIEF, COSTING, run1, "POSTED");
        assertThat(costingEntry(run1, "COSTING"))
                .containsExactlyInAnyOrder(
                        "2027-01-31 632 - 1800000",
                        "2027-01-31 6278 - -800000",
                        "2027-01-31 621 L1 -60000000",
                        "2027-01-31 621 L2 -20500000",
                        "2027-01-31 621 L3 -26000000",
                        "2027-01-31 622 - -22000000",
                        "2027-01-31 6271 - -7900000",
                        "2027-01-31 6277 - -7000000",
                        "2027-01-31 154 L1 82500000",
                        "2027-01-31 154 L2 24500000",
                        "2027-01-31 154 L3 29440000",
                        "2027-01-31 154 - 200000",
                        "2027-01-31 155 - 5760000");
        assertThat(costingEntry(run1, "COSTING_LATE"))
                .containsExactlyInAnyOrder("2027-02-08 632 - 300000", "2027-02-08 155 - -300000");
        assertReconciled("2027-01-31", "20900000", "5000000", "75000000", Map.of("L1", "5000000", "L3", "6700000"));
        assertReconciled("2027-02-08", "20900000", "5000000", "65400000", Map.of("L1", "5000000", "L3", "6700000"));

        // 25. Kho đã chốt tới 31/01.
        refused(
                Who.FOREMAN,
                Who.KEEPER,
                MOVES,
                MOVES + "/from-source",
                source(l3, "MATERIAL_RETURN", "2027-01-31", "OC 1"),
                "MEP-ACC-COSTING-CLOSED");

        // 26. Bán theo giá đã sửa.
        on("2027-02-15");
        UUID delivery3 = sell("2027-02-15", "10");
        drain();
        assertEntry("STOCK_ISSUE", delivery3, "632 1600000", "155 -1600000");

        // 27. Làm xong L1.
        on("2027-02-20");
        report(shop1, "2027-02-20", work(l1, 2, worker1, "90", "50", "0"));
        UUID receipt4 = move(l1, "PRODUCTION_RECEIPT", "2027-02-20", "G01 50");
        close(l1, "2027-02-20", "Hỏng 50 ghế ở công đoạn cắt");

        // 28. Làm xong L3.
        on("2027-02-22");
        report(shop2, "2027-02-22", work(l3, 2, worker2, "50", "20", "0"));
        UUID receipt5 = move(l3, "PRODUCTION_RECEIPT", "2027-02-22", "G02 20");
        close(l3, "2027-02-22", null);
        drain();
        assertEntry("STOCK_RECEIPT", receipt4, "155 7750000", "154 -7750000");
        assertEntry("STOCK_RECEIPT", receipt5, "155 7780000", "154 -7780000");

        // 29, 30. Hóa đơn bán và chi phí tháng 2.
        on("2027-02-25");
        UUID invoice2 = invoice("2027-02-25", Map.of(delivery2, "60", delivery3, "10"));
        issue("SALES_INVOICE", invoice2, "00000002", "2027-02-25");
        assertEntry("SALES_INVOICE", invoice2, "131:KH1 15400000", "511 -14000000", "33311 -1400000");
        on("2027-02-28");
        voucher(
                "2027-02-28",
                "Lương tháng 2",
                org,
                line("622", "1600000", shop1),
                line("622", "1000000", shop2),
                line("334", "-2600000", null));
        voucher(
                "2027-02-28",
                "Chi phí chung tháng 2",
                org,
                line("6277", "1400000", factory),
                line("112", "-1400000", null));

        // 31. Giá thành tháng 2.
        on("2027-03-03");
        UUID run2 = closeFebruary();

        // Mục 8: chỉ đảo được tháng chốt gần nhất; đảo tháng 2 rồi chốt lại ra đúng số cũ.
        MvcResult early = call(Who.ACCOUNTANT, postJson(COSTING + "/" + run1 + "/reverse", "{}"));
        assertRefused(early, "MEP-ACC-COSTING-INVALID");
        UUID reversal = id(ok(Who.ACCOUNTANT, postJson(COSTING + "/" + run2 + "/reverse", "{}")));
        submit(Who.ACCOUNTANT, COSTING, reversal);
        approve(Who.CHIEF, COSTING, reversal, "POSTED");
        assertReconciled("2027-02-28", "20900000", "5000000", "79330000", null);
        closeFebruary();
        assertSalesReport();
        assertProductionReports();

        assertThat(count("select count(*) from acc.posting_event where status <> 'POSTED'"))
                .as("không sự kiện nào nằm ở hàng đợi lỗi")
                .isZero();
        integrityJob.run();
        assertThat(count("select count(*) from plt.document_integrity_issue"))
                .as("mã băm của mọi chứng từ đã ghi sổ còn khớp")
                .isZero();
    }

    /** Mục 2 của docs/phases/gd5/data/README.md; tháng 2 đã bị đảo rồi chốt lại nên cũng kiểm dấu của phiếu đảo. */
    private void assertSalesReport() throws Exception {
        String total = "54000000 43200000 10800000 20.00";
        assertSales(
                "2027-01-01",
                "2027-02-28",
                "MONTH",
                total,
                "2027-01 40000000 32000000 8000000 20.00",
                "2027-02 14000000 11200000 2800000 20.00");
        assertSales(
                "2027-01-01",
                "2027-02-28",
                "CUSTOMER",
                total,
                "KH1 54000000 41900000 12100000 22.41",
                "- 0 1300000 -1300000 -");
        assertSalesReconciled("2027-01-01", "2027-01-31", "40000000", "32000000 0 800000 32800000", "0 0");
        assertSalesReconciled("2027-02-01", "2027-02-20", "0", "300000 10900000 0 11200000", "2 10900000");
        assertSalesReconciled("2027-02-01", "2027-02-28", "14000000", "11200000 0 0 11200000", "0 0");
    }

    /** Mục 4 của docs/phases/gd5/data/README.md. */
    private void assertProductionReports() throws Exception {
        String[] scrap = {"goodQuantity", "rejectedQuantity", "scrapPercent"};
        assertThat(reportRows(report("scrap?from=2027-01-01&to=2027-01-31&groupBy=WORKSHOP"), scrap))
                .containsExactly("PX1 1050 50 4.55", "PX2 340 0 0");
        assertThat(reportRows(report("scrap?from=2027-01-01&to=2027-02-28&groupBy=WORKSHOP"), scrap))
                .contains("PX1 1100 50 4.35");
        JsonNode operations = report("scrap?from=2027-01-01&to=2027-01-31&groupBy=OPERATION");
        assertThat(reportRows(operations, scrap)).contains("G01 550 50 8.33");

        JsonNode labor = report("labor-cost?fromMonth=2027-01-01&toMonth=2027-02-01");
        assertThat(reportRows(labor, "laborCost", "receivedQuantity", "costPerUnit"))
                .containsExactly("G01 16600000 550 30182", "G02 5000000 80 62500", "KG01 3000000 100 30000");
        assertThat(figures(labor, "totalLaborCost")).isEqualTo("24600000");

        assertTurnoverMatchesValuation("2027-01", "2027-01");
        assertTurnoverMatchesValuation("2027-01", "2027-02");
    }

    /** Chốt tháng 2 rồi so mục 5 và 6 của bộ số liệu. */
    private UUID closeFebruary() throws Exception {
        UUID run = submitted(Who.ACCOUNTANT, COSTING, costing(2));
        assertSheets(run, "L1 7500000 150000 0", "L3 8200000 410000 0");
        approve(Who.CHIEF, COSTING, run, "POSTED");
        assertThat(costingEntry(run, "COSTING"))
                .containsExactlyInAnyOrder(
                        "2027-02-28 622 - -2600000",
                        "2027-02-28 6277 - -1400000",
                        "2027-02-28 154 L1 2750000",
                        "2027-02-28 154 L3 1080000",
                        "2027-02-28 155 - 170000");
        assertThat(costingEntry(run, "COSTING_LATE")).isEmpty();
        assertReconciled("2027-02-28", "20900000", "5000000", "79500000", Map.of());
        Map<String, String> balances = ledgerBalances();
        balances.values().removeIf("0"::equals);
        assertThat(balances).containsExactlyInAnyOrderEntriesOf(BALANCES);

        assertStock(items.get("GO"), materials, "575", "0", "575", "11500000");
        assertStock(items.get("OC"), materials, "320", "0", "320", "2560000");
        assertStock(items.get("SON"), materials, "50", "0", "50", "6000000");
        assertStock(items.get("THUNG"), materials, "20", "0", "20", "340000");
        assertStock(items.get("PL"), materials, "50", "0", "50", "500000");
        assertStock(items.get("KG01"), materials, "20", "0", "20", "5000000");
        assertStock(items.get("G01"), finished, "250", "0", "250", "39526786");
        assertStock(items.get("G01"), selling, "30", "0", "30", "4773214");
        assertStock(items.get("G02"), finished, "80", "0", "80", "35200000");
        return run;
    }

    // ---- dựng doanh nghiệp ----

    private void setUpCompany(String costingMethod) throws Exception {
        createPeople();
        org = unit("DV1", "LEGAL_ENTITY", null);
        factory = unit("NM", "FACTORY", org);
        shop1 = unit("PX1", "WORKSHOP", factory);
        shop2 = unit("PX2", "WORKSHOP", factory);
        piece = create(Who.ADMIN, "/api/uoms", body("code", "CAI", "name", "Cái", "decimals", 0));
        UUID kilogram = create(Who.ADMIN, "/api/uoms", body("code", "KG", "name", "Kilôgam", "decimals", 3));
        UUID litre = create(Who.ADMIN, "/api/uoms", body("code", "LIT", "name", "Lít", "decimals", 3));
        item("GO", "RAW_MATERIAL", kilogram);
        item("OC", "RAW_MATERIAL", piece);
        item("SON", "RAW_MATERIAL", litre);
        item("THUNG", "RAW_MATERIAL", piece);
        item("PL", "RAW_MATERIAL", kilogram);
        item("KG01", "SEMI_FINISHED", piece);
        item("G01", "FINISHED_GOOD", piece);
        item("G02", "FINISHED_GOOD", piece);
        materials = warehouse("K-VT");
        finished = warehouse("K-PX");
        selling = warehouse("K-TP");
        supplier = create(
                Who.BUYER, "/api/suppliers", body("code", "NCC1", "name", "Nhà cung cấp 1", "paymentTermDays", 30));
        approvePartner(Who.CHIEF, "/api/suppliers", supplier);
        customer = customer("KH1", 30, "100000000");
        partnerCodes.putAll(Map.of(supplier, "NCC1", customer, "KH1"));
        ok(Who.CHIEF, postJson("/api/fiscal-years", "{\"year\":2027}"));
        MvcResult policy = call(Who.CHIEF, get("/api/costing-policy"));
        ok(
                Who.CHIEF,
                put("/api/costing-policy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(text(body("method", costingMethod)))
                        .header("If-Match", etag(policy)));

        bom("KG01", material("GO", kilogram, "10"), scrapLine("PL", kilogram, "0.5", "10000"));
        bom("G01", material("GO", kilogram, "4"), material("OC", piece, "1"), material("SON", litre, "0.1"));
        bom(
                "G02",
                material("KG01", piece, "1"),
                material("OC", piece, "1"),
                material("SON", litre, "0.5"),
                material("THUNG", piece, "1"));
        UUID center1 = workCenter("TT1", shop1);
        UUID center2 = workCenter("TT2", shop2);
        routing("KG01", center2, "Cắt", "9000", "Hàn", "18000");
        routing("G01", center1, "Cắt", "10000", "Lắp", "15000");
        routing("G02", center2, "Lắp", "18000", "Sơn", "36000");
        plannedCost("G01", "155000");
        plannedCost("KG01", "240000");
        worker1 = create(Who.HR, "/api/employees", body("code", "NV1", "fullName", "Công nhân 1", "orgUnitId", shop1));
        worker2 = create(Who.HR, "/api/employees", body("code", "NV2", "fullName", "Công nhân 2", "orgUnitId", shop2));
        ok(
                Who.ACCOUNTANT,
                postJson(
                        "/api/cost-allocation-bases",
                        text(body("orgUnitId", shop2, "element", "LABOR", "basis", "PIECEWORK"))));
    }

    private void item(String code, String type, UUID uom) throws Exception {
        items.put(
                code,
                create(
                        Who.ADMIN,
                        "/api/items",
                        body("code", code, "name", "Mặt hàng " + code, "itemType", type, "baseUomId", uom)));
    }

    private UUID warehouse(String code) throws Exception {
        return create(
                Who.ADMIN,
                "/api/warehouses",
                body("code", code, "name", "Kho " + code, "warehouseType", "STANDARD", "orgUnitId", factory));
    }

    private UUID workCenter(String code, UUID shop) throws Exception {
        return create(Who.FOREMAN, "/api/work-centers", body("code", code, "name", "Tổ " + code, "orgUnitId", shop));
    }

    private Map<String, Object> material(String item, UUID uom, String quantity) {
        return body("kind", "MATERIAL", "itemId", items.get(item), "uomId", uom, "quantity", quantity);
    }

    private Map<String, Object> scrapLine(String item, UUID uom, String quantity, String unitValue) {
        return body(
                "kind",
                "SCRAP",
                "itemId",
                items.get(item),
                "uomId",
                uom,
                "quantity",
                quantity,
                "estimatedUnitValue",
                unitValue);
    }

    private void bom(String item, Object... lines) throws Exception {
        activate(
                "/api/boms",
                body(
                        "itemId",
                        items.get(item),
                        "effectiveFrom",
                        "2027-01-01",
                        "outputQuantity",
                        "1",
                        "lines",
                        List.of(lines)));
    }

    private void routing(String item, UUID center, String first, String firstRate, String second, String secondRate)
            throws Exception {
        activate(
                "/api/routings",
                body(
                        "itemId",
                        items.get(item),
                        "effectiveFrom",
                        "2027-01-01",
                        "operations",
                        List.of(
                                body("name", first, "workCenterId", center, "pieceRate", firstRate),
                                body("name", second, "workCenterId", center, "pieceRate", secondRate))));
    }

    private void activate(String base, Map<String, Object> request) throws Exception {
        UUID version = create(Who.FOREMAN, base, request);
        ok(
                Who.FOREMAN,
                postJson(base + "/" + version + "/activate", "{}")
                        .header("If-Match", etag(Who.FOREMAN, base, version)));
    }

    private void plannedCost(String item, String unitCost) throws Exception {
        ok(
                Who.ACCOUNTANT,
                postJson(
                        "/api/planned-costs",
                        text(body("itemId", items.get(item), "effectiveFrom", "2027-01-01", "unitCost", unitCost))));
    }

    // ---- nghiệp vụ ----

    /** Đơn mua, nhập đủ, hóa đơn cùng giá: 107,7 triệu và 10,77 triệu thuế. */
    private void buyMaterials() throws Exception {
        List<Object> lines = new ArrayList<>();
        Map<String, String> prices = Map.of("GO", "20000", "OC", "8000", "SON", "120000", "THUNG", "17000");
        Map<String, String> quantities = Map.of("GO", "4000", "OC", "1000", "SON", "150", "THUNG", "100");
        for (String code : List.of("GO", "OC", "SON", "THUNG")) {
            UUID item = items.get(code);
            lines.add(body(
                    "itemId",
                    item,
                    "uomId",
                    UUID.fromString(
                            read(Who.ADMIN, "/api/items", item).get("baseUomId").asString()),
                    "quantity",
                    quantities.get(code),
                    "unitPrice",
                    prices.get(code)));
        }
        UUID purchase = submitted(
                Who.BUYER,
                PURCHASE_ORDERS,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-01-03",
                        "supplierId",
                        supplier,
                        "warehouseId",
                        materials,
                        "description",
                        "Mua vật tư",
                        "lines",
                        lines));
        JsonNode approved = approve(Who.DIRECTOR, PURCHASE_ORDERS, purchase, "APPROVED");
        List<Object> received = new ArrayList<>();
        for (String code : quantities.keySet()) {
            received.add(body("sourceLineId", lineOf(approved, items.get(code)), "quantity", quantities.get(code)));
        }
        UUID receipt = submitted(
                Who.BUYER_2,
                MOVES,
                MOVES + "/from-source",
                fromSource("PURCHASE_ORDER", purchase, "2027-01-03", received.toArray()));
        approve(Who.KEEPER, MOVES, receipt, "POSTED");
        drain();
        assertEntry("STOCK_RECEIPT", receipt, "152 107700000", "3388:NCC1 -107700000");
        JsonNode open = items(Who.ACCOUNTANT, "/api/receipt-lines?supplierId=" + supplier);
        List<Object> invoiced = new ArrayList<>();
        for (String code : quantities.keySet()) {
            invoiced.add(body(
                    "receiptLineId",
                    movedLine(open, receipt, items.get(code)),
                    "quantity",
                    quantities.get(code),
                    "unitPrice",
                    prices.get(code)));
        }
        UUID invoice = submitted(
                Who.ACCOUNTANT,
                SUPPLIER_INVOICES,
                body(
                        "kind",
                        "GOODS",
                        "orgUnitId",
                        factory,
                        "docDate",
                        "2027-01-03",
                        "supplierId",
                        supplier,
                        "invoiceNo",
                        "0000001",
                        "invoiceDate",
                        "2027-01-03",
                        "description",
                        "Hóa đơn vật tư",
                        "lines",
                        invoiced));
        approve(Who.CHIEF, SUPPLIER_INVOICES, invoice, "APPROVED");
        drain();
        assertEntry("SUPPLIER_INVOICE", invoice, "3388:NCC1 107700000", "1331 10770000", "331:NCC1 -118470000");
    }

    private Map<String, Object> order(UUID shop, String day, String item, String quantity, UUID receiptWarehouse) {
        return body(
                "orgUnitId",
                shop,
                "docDate",
                day,
                "itemId",
                items.get(item),
                "quantity",
                quantity,
                "materialWarehouseId",
                materials,
                "receiptWarehouseId",
                receiptWarehouse,
                "startDate",
                day,
                "dueDate",
                "2027-02-28",
                "description",
                "Sản xuất " + item);
    }

    private UUID productionOrder(
            String name, UUID shop, String day, String item, String quantity, UUID receiptWarehouse) throws Exception {
        UUID id = submitted(Who.FOREMAN, ORDERS, order(shop, day, item, quantity, receiptWarehouse));
        approve(Who.DIRECTOR, ORDERS, id, "APPROVED");
        names.put(id, name);
        return id;
    }

    /** Thân phiếu kho của lệnh; mỗi dòng viết "mã số lượng". */
    private Map<String, Object> source(UUID order, String type, String day, String... lines) throws Exception {
        JsonNode view = read(Who.FOREMAN, ORDERS, order);
        List<Object> requested = new ArrayList<>();
        for (String line : lines) {
            String[] parts = line.split(" ");
            UUID source = order;
            if (!"PRODUCTION_RECEIPT".equals(type)) {
                for (JsonNode material : view.get("materials")) {
                    if (material.get("itemId")
                            .asString()
                            .equals(items.get(parts[0]).toString())) {
                        source = id(material);
                    }
                }
            }
            requested.add(body("sourceLineId", source, "quantity", parts[1]));
        }
        Map<String, Object> request = fromSource("PRODUCTION_ORDER", order, day, requested.toArray());
        request.put("moveType", type);
        return request;
    }

    /** Quản đốc lập phiếu kho của lệnh, thủ kho duyệt; chưa hạch toán. */
    private UUID move(UUID order, String type, String day, String... lines) throws Exception {
        UUID move = submitted(Who.FOREMAN, MOVES, MOVES + "/from-source", source(order, type, day, lines));
        approve(Who.KEEPER, MOVES, move, "POSTED");
        return move;
    }

    /** Dòng báo công đoạn: giờ công, số đạt, số hỏng. */
    private Map<String, Object> work(UUID order, int opNo, UUID worker, String hours, String good, String rejected)
            throws Exception {
        JsonNode operation = read(Who.FOREMAN, ORDERS, order).get("operations").get(opNo - 1);
        return body(
                "operationId",
                id(operation),
                "employeeId",
                worker,
                "laborHours",
                hours,
                "goodQuantity",
                good,
                "rejectedQuantity",
                rejected);
    }

    private static Map<String, Object> reportBody(UUID shop, String day, Object... lines) {
        return body("orgUnitId", shop, "docDate", day, "shift", "CA1", "lines", List.of(lines));
    }

    private void report(UUID shop, String day, Object... lines) throws Exception {
        UUID report = submitted(Who.FOREMAN, REPORTS, reportBody(shop, day, lines));
        approve(Who.DIRECTOR, REPORTS, report, "POSTED");
    }

    private void close(UUID order, String day, String reason) throws Exception {
        Map<String, Object> request = body("closedOn", day);
        if (reason != null) {
            request.put("reason", reason);
        }
        ok(
                Who.FOREMAN,
                postJson(ORDERS + "/" + order + "/close", text(request))
                        .header("If-Match", etag(Who.FOREMAN, ORDERS, order)));
    }

    /** Đơn bán G01 từ K-TP giá 200.000 và phiếu xuất giao đủ; trả id phiếu xuất. */
    private UUID sell(String day, String quantity) throws Exception {
        UUID order = submitted(
                Who.SELLER,
                SALES_ORDERS,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        day,
                        "customerId",
                        customer,
                        "warehouseId",
                        selling,
                        "description",
                        "Bán ghế",
                        "lines",
                        List.of(body(
                                "itemId",
                                items.get("G01"),
                                "uomId",
                                piece,
                                "quantity",
                                quantity,
                                "unitPrice",
                                "200000"))));
        JsonNode approved = approve(Who.SALES_MANAGER, SALES_ORDERS, order, "APPROVED");
        UUID delivery = submitted(
                Who.SELLER,
                MOVES,
                MOVES + "/from-source",
                fromSource(
                        "SALES_ORDER",
                        order,
                        day,
                        body("sourceLineId", lineOf(approved, items.get("G01")), "quantity", quantity)));
        approve(Who.KEEPER, MOVES, delivery, "POSTED");
        return delivery;
    }

    private UUID invoice(String day, Map<UUID, String> deliveries) throws Exception {
        JsonNode open = items(Who.ACCOUNTANT, "/api/delivery-lines?customerId=" + customer);
        List<Object> lines = new ArrayList<>();
        for (Map.Entry<UUID, String> delivery : deliveries.entrySet()) {
            lines.add(body(
                    "deliveryLineId",
                    movedLine(open, delivery.getKey(), items.get("G01")),
                    "quantity",
                    delivery.getValue()));
        }
        UUID invoice = submitted(
                Who.ACCOUNTANT,
                SALES_INVOICES,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        day,
                        "customerId",
                        customer,
                        "description",
                        "Bán ghế",
                        "lines",
                        lines));
        approve(Who.CHIEF, SALES_INVOICES, invoice, "APPROVED");
        return invoice;
    }

    private Map<String, Object> costing(int month) {
        return body("orgUnitId", org, "year", 2027, "month", month);
    }

    // ---- khẳng định ----

    private void assertReserved(String item, String reserved) throws Exception {
        JsonNode rows =
                items(Who.ACCOUNTANT, "/api/stock-balances?itemId=" + items.get(item) + "&warehouseId=" + materials);
        assertAmount(rows.get(0), "reservedQuantity", reserved);
    }

    /** Bảng giá thành: lệnh, tổng giá thành, đơn vị, dở dang cuối. */
    private void assertSheets(UUID run, String... expected) throws Exception {
        List<String> actual = new ArrayList<>();
        for (JsonNode sheet : ok(Who.ACCOUNTANT, get(COSTING + "/" + run)).get("sheets")) {
            BigDecimal closing = amount(sheet, "closingMaterial")
                    .add(amount(sheet, "closingLabor"))
                    .add(amount(sheet, "closingOverhead"));
            actual.add(names.get(UUID.fromString(sheet.get("productionOrderId").asString())) + " "
                    + plain(amount(sheet, "totalCost")) + " " + plain(amount(sheet, "unitCost")) + " "
                    + plain(closing));
        }
        assertThat(actual).containsExactlyInAnyOrder(expected);
    }

    /** Mục 4: chia 622 và 627 của tháng 1. */
    private void assertAllocations(UUID run) throws Exception {
        List<String> actual = new ArrayList<>();
        for (JsonNode part : ok(Who.ACCOUNTANT, get(COSTING + "/" + run + "/allocations"))) {
            actual.add(part.get("accountCode").asString() + " "
                    + names.get(UUID.fromString(part.get("productionOrderId").asString())) + " "
                    + plain(amount(part, "amount")));
        }
        assertThat(actual)
                .containsExactlyInAnyOrder(
                        "622 L1 15000000",
                        "622 L2 3000000",
                        "622 L3 4000000",
                        "6271 L1 5000000",
                        "6271 L2 1183673",
                        "6271 L3 1716327",
                        "6277 L1 5000000",
                        "6277 L2 816327",
                        "6277 L3 1183673");
    }

    /** Bút toán giá thành cộng theo tài khoản và lệnh: "ngày tài-khoản lệnh số-tiền", không có lệnh là "-". */
    private List<String> costingEntry(UUID run, String source) {
        return inTenant(() -> jdbc.sql("""
                        select e.entry_date, l.account_code, l.production_order_id, sum(l.debit - l.credit) as net
                        from acc.journal_entry e join acc.journal_line l on l.journal_entry_id = e.id
                        where e.source_type = :source and e.source_doc_id = :run
                        group by 1, 2, 3 having sum(l.debit - l.credit) <> 0
                        """)
                .param("source", source)
                .param("run", run)
                .query((rs, i) -> rs.getString(1) + " " + rs.getString(2) + " " + orderName(rs.getObject(3, UUID.class))
                        + " " + plain(rs.getBigDecimal(4)))
                .list());
    }

    private List<String> stockEntry(UUID move) {
        return inTenant(() -> jdbc.sql("""
                        select l.account_code, l.production_order_id, sum(l.debit - l.credit) as net
                        from acc.journal_entry e join acc.journal_line l on l.journal_entry_id = e.id
                        where e.source_doc_id = :move group by 1, 2
                        """)
                .param("move", move)
                .query((rs, i) -> rs.getString(1) + " " + orderName(rs.getObject(2, UUID.class)) + " "
                        + plain(rs.getBigDecimal(3)))
                .list());
    }

    private String orderName(UUID order) {
        return order == null ? "-" : names.getOrDefault(order, "?");
    }

    /** Hai bên của màn đối chiếu bằng số tính tay; {@code orders} là dở dang theo lệnh, null là không xét. */
    private void assertReconciled(
            String date, String raw, String semiFinished, String goods, Map<String, String> orders) throws Exception {
        JsonNode result = ok(Who.ACCOUNTANT, get("/api/inventory-reconciliation?date=" + date));
        Map<String, String> want = Map.of("152", raw, "154", semiFinished, "155", goods);
        assertThat(result.get("matched").asBoolean()).as(result.toString()).isTrue();
        assertThat(result.get("waitingEvents").asLong()).isZero();
        assertThat(result.get("errorEvents").asLong()).isZero();
        for (JsonNode account : result.get("accounts")) {
            String expected = want.getOrDefault(account.get("accountCode").asString(), "0");
            assertAmount(account, "stockValue", expected);
            assertAmount(account, "ledgerBalance", expected);
        }
        if (orders != null) {
            Map<String, String> actual = new HashMap<>();
            for (JsonNode order : result.get("workInProgress")) {
                actual.put(
                        Objects.requireNonNull(numbers().get(order.get("docNo").asString())),
                        plain(amount(order, "balance")));
            }
            assertThat(actual).as("154 theo lệnh ngày %s", date).isEqualTo(orders);
        }
    }

    /** Tên lệnh trong bộ số liệu theo số chứng từ. */
    private Map<String, String> numbers() throws Exception {
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<UUID, String> order : names.entrySet()) {
            result.put(read(Who.FOREMAN, ORDERS, order.getKey()).get("docNo").asString(), order.getValue());
        }
        return result;
    }

    private List<String> layers(String item, UUID warehouse) {
        return inTenant(() -> jdbc.sql("""
                        select remaining_quantity, remaining_value from inv.cost_layer
                        where item_id = :item and warehouse_id = :warehouse and remaining_quantity > 0 order by seq
                        """)
                .param("item", items.get(item))
                .param("warehouse", warehouse)
                .query((rs, i) -> plain(rs.getBigDecimal(1)) + " " + plain(rs.getBigDecimal(2)))
                .list());
    }
}
