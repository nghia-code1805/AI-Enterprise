package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.MepWorkerIntegrationTest;

/**
 * Lệnh đang làm và chi phí dở dang đầu kỳ (thiết kế GĐ 3 mục 10) theo số tính tay ở {@code docs/phases/gd3/data/README.md}, mục 11:
 * nhập lệnh, duyệt, nhập tồn đầu kỳ, nhập dở dang, đối chiếu 154, ghi sổ số dư đầu kỳ rồi tính giá thành tháng đầu tiên.
 */
@MepWorkerIntegrationTest
class OpeningProductionIT extends GateScenario {

    private static final String ORDERS = "/api/production-orders";
    private static final String BALANCES = "/api/opening-balances";
    private static final String COSTING = "/api/costing-runs";
    private static final String BATCHES = "/api/import-batches";
    private static final String ORDER_HEADER = "order_no,conversion_date,workshop_code,item_code,quantity,"
            + "material_warehouse_code,receipt_warehouse_code,due_date,material_code,material_quantity\n";
    private static final String WIP_HEADER = "order_no,account_code,material_amount,labor_amount,overhead_amount\n";
    private static final String STOCK_HEADER = "conversion_date,warehouse_code,item_code,quantity,value\n";
    private static final String BOTH_ORDERS = ORDER_HEADER + """
            LSX-88,2027-02-01,PX,GHE,100,KHO,KHO,2027-02-28,GO,150
            LSX-89,2027-02-01,PX,GHE,20,KHO,KHO,2027-02-28,,
            """;
    private static final String[] IMPORT = {
        "platform.import-batch:read", "platform.import-batch:create", "platform.import-batch:post"
    };

    private final Map<String, UUID> items = new HashMap<>();
    private UUID shop;
    private UUID warehouse;
    private UUID kilogram;
    private UUID piece;

    @Test
    void ordersInProgressCarryTheirCostIntoTheFirstCostingMonth() throws Exception {
        setUpCompany();
        load(Who.FOREMAN, "OPENING_PRODUCTION_ORDER", BOTH_ORDERS);
        UUID first = order("LSX-88");
        UUID second = order("lsx-89");
        JsonNode draft = read(Who.FOREMAN, ORDERS, first);
        assertThat(draft.get("openingRef").asString()).isEqualTo("LSX-88");
        assertThat(draft.get("docDate").asString()).isEqualTo("2027-02-01");
        assertThat(lines(draft)).as("vật tư còn phải xuất, phế liệu theo BOM").containsExactly("GO 150", "PL 10");
        assertThat(lines(read(Who.FOREMAN, ORDERS, second)))
                .as("đã xuất hết vật tư")
                .containsExactly("PL 2");
        MvcResult edited = call(
                Who.FOREMAN,
                put(ORDERS + "/" + first)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(text(orderBody()))
                        .header("If-Match", etag(Who.FOREMAN, ORDERS, first)));
        assertRefused(edited, "MEP-MFG-ORDER-INVALID");

        assertThat(upload(Who.ACCOUNTANT, "OPENING_WIP", WIP_HEADER + "LSX-88,154,1,,\n")
                        .get("errorRows")
                        .asInt())
                .as("lệnh chưa duyệt")
                .isEqualTo(1);
        submit(Who.FOREMAN, ORDERS, first);
        assertRefused(
                callAs(Who.FOREMAN, approval(Who.FOREMAN, ORDERS, first), "manufacturing.order:approve"),
                "MEP-PLT-SELF-APPROVAL");
        approve(Who.DIRECTOR, ORDERS, first, "APPROVED");
        submit(Who.FOREMAN, ORDERS, second);
        approve(Who.DIRECTOR, ORDERS, second, "APPROVED");

        // Số dư đầu kỳ: 154 = 7.000.000 + 2.000.000 dở dang + 2.400.000 khung trong kho.
        UUID balance = create(
                Who.ACCOUNTANT,
                BALANCES,
                body("orgUnitId", org, "docDate", "2027-02-01", "description", "Số dư chuyển từ phần mềm cũ"));
        load(Who.ACCOUNTANT, "OPENING_ACCOUNT", """
                account_code,debit,credit,description
                112,100000000,,
                152,6000000,,
                154,11400000,,
                41111,,117400000,
                """);
        load(Who.ACCOUNTANT, "OPENING_WIP", WIP_HEADER + """
                LSX-88,154,5000000,1200000,800000
                LSX-89,154,1600000,300000,100000
                """);
        MvcResult mismatch = call(Who.ACCOUNTANT, postJson(BALANCES + "/" + balance + "/submit", "{}"));
        assertRefused(mismatch, "MEP-ACC-OPENING-BALANCE-MISMATCH");
        assertThat(content(mismatch)).as("khung chưa nhập tồn").contains("wipItems", "9000000");

        load(Who.KEEPER, "OPENING_STOCK", STOCK_HEADER + """
                2027-02-01,KHO,GO,300,6000000
                2027-02-01,KHO,KHUNG,10,2400000
                """);
        UUID stock = UUID.fromString(inTenant(() ->
                jdbc.sql("select id from inv.stock_move").query(String.class).single()));
        submit(Who.KEEPER, MOVES, stock);
        assertThat(ok(Who.ACCOUNTANT, get(BALANCES + "/" + balance))
                        .get("reconciled")
                        .asBoolean())
                .as("phiếu chưa duyệt chưa tính")
                .isFalse();
        approve(Who.KEEPER_2, MOVES, stock, "POSTED");

        submit(Who.ACCOUNTANT, BALANCES, balance);
        approve(Who.CHIEF, BALANCES, balance, "POSTED");
        assertThat(ok(Who.ACCOUNTANT, get(BALANCES + "/" + balance + "/wip-lines"))
                        .get("items")
                        .size())
                .isEqualTo(2);
        assertThat(entry(balance, first, second))
                .containsExactlyInAnyOrder(
                        "112 - 100000000",
                        "152 - 6000000",
                        "154 - 2400000",
                        "154 LSX-88 7000000",
                        "154 LSX-89 2000000",
                        "41111 - -117400000");
        assertThat(ok(Who.ACCOUNTANT, get("/api/inventory-reconciliation?date=2027-02-01"))
                        .get("matched")
                        .asBoolean())
                .isTrue();

        runFebruary(first, second);

        integrityJob.run();
        assertThat(count("select count(*) from plt.document_integrity_issue")).isZero();
    }

    /** Tháng đầu: LSX-88 nhập 75 trong 100, LSX-89 nhập đủ 20 rồi đóng; 622 2.000.000 và 627 1.000.000 chia theo 621. */
    private void runFebruary(UUID first, UUID second) throws Exception {
        on("2027-02-20");
        move(first, "PRODUCTION_ISSUE", materialLine(first, "GO"), "150");
        UUID missing = create(Who.FOREMAN, MOVES + "/from-source", source(first, "PRODUCTION_RECEIPT", first, "75"));
        assertRefused(
                call(Who.FOREMAN, postJson(MOVES + "/" + missing + "/submit", "{}")), "MEP-MFG-PLANNED-COST-MISSING");
        ok(
                Who.ACCOUNTANT,
                postJson(
                        "/api/planned-costs",
                        text(body("itemId", items.get("GHE"), "effectiveFrom", "2027-02-01", "unitCost", "100000"))));
        submit(Who.FOREMAN, MOVES, missing);
        approve(Who.KEEPER, MOVES, missing, "POSTED");
        move(second, "PRODUCTION_RECEIPT", second, "20");
        ok(
                Who.FOREMAN,
                postJson(ORDERS + "/" + second + "/close", text(body("closedOn", "2027-02-20")))
                        .header("If-Match", etag(Who.FOREMAN, ORDERS, second)));
        UUID voucher = submitted(
                Who.ACCOUNTANT,
                "/api/journal-vouchers",
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-02-20",
                        "description",
                        "Chi phí tháng 2",
                        "lines",
                        List.of(
                                body("accountCode", "622", "debit", "2000000", "orgUnitId", shop),
                                body("accountCode", "6271", "debit", "1000000", "orgUnitId", shop),
                                body("accountCode", "334", "credit", "3000000"))));
        approve(Who.CHIEF, "/api/journal-vouchers", voucher, "POSTED");
        drain();
        for (String element : List.of("LABOR", "OVERHEAD")) {
            ok(
                    Who.ACCOUNTANT,
                    postJson(
                            "/api/cost-allocation-bases",
                            text(body("orgUnitId", shop, "element", element, "basis", "MATERIAL_COST"))));
        }

        on("2027-03-02");
        UUID run = submitted(Who.ACCOUNTANT, COSTING, body("orgUnitId", org, "year", 2027, "month", 2));
        Map<String, JsonNode> sheets = new HashMap<>();
        for (JsonNode sheet : ok(Who.ACCOUNTANT, get(COSTING + "/" + run)).get("sheets")) {
            sheets.put(sheet.get("productionOrderId").asString(), sheet);
        }
        JsonNode open = sheets.get(first.toString());
        assertAmount(open, "openingMaterial", "5000000");
        assertAmount(open, "openingLabor", "1200000");
        assertAmount(open, "openingOverhead", "800000");
        assertAmount(open, "closingMaterial", "2000000");
        assertAmount(open, "totalCost", "11000000");
        assertAmount(open, "varianceAmount", "3500000");
        JsonNode closed = sheets.get(second.toString());
        assertAmount(closed, "openingMaterial", "1600000");
        assertAmount(closed, "totalCost", "2000000");
        assertAmount(closed, "varianceAmount", "0");
        approve(Who.CHIEF, COSTING, run, "POSTED");
        assertStock(items.get("GHE"), warehouse, "95", "0", "95", "13000000");
        JsonNode reconciliation = ok(Who.ACCOUNTANT, get("/api/inventory-reconciliation?date=2027-02-28"));
        assertThat(reconciliation.get("matched").asBoolean()).isTrue();
        assertThat(reconciliation.get("workInProgress").size()).isEqualTo(1);
        assertAmount(reconciliation.get("workInProgress").get(0), "balance", "2000000");
    }

    @Test
    void wrongRowsAreReportedAndAnOldOrderIsLoadedOnlyOnce() throws Exception {
        setUpCompany();
        JsonNode batch = upload(Who.FOREMAN, "OPENING_PRODUCTION_ORDER", ORDER_HEADER + """
                A,2027-02-01,PX,GHE,10,KHO,KHO,2027-02-28,GO,5
                B,2027-02-15,PX,GHE,10,KHO,KHO,2027-02-28,GO,5
                C,2027-02-01,DV1,GHE,10,KHO,KHO,2027-02-28,GO,5
                D,2027-02-01,PX,GO,10,KHO,KHO,2027-02-28,PL,5
                E,2027-02-01,PX,KHUNG,10,KHO,KHO,2027-02-28,GO,5
                F,2027-02-01,PX,GHE,0,KHO,KHO,2027-02-28,GO,5
                G,2027-02-01,PX,GHE,10,KHONG,KHO,2027-02-28,GO,5
                H,2027-02-01,PX,GHE,10,KHO,KHO,2027-01-28,GO,5
                I,2027-02-01,PX,GHE,10,KHO,KHO,2027-02-28,GHE,5
                J,2027-02-01,PX,GHE,10,KHO,KHO,2027-02-28,GO,
                K,2027-02-01,PX,GHE,10,KHO,KHO,2027-02-28,,5
                a,2027-02-01,PX,GHE,11,KHO,KHO,2027-02-28,PL,5
                A,2027-02-01,PX,GHE,10,KHO,KHO,2027-02-28,GO,6
                A,2027-02-01,PX,GHE,10,KHO,KHO,2027-02-28,,
                """);
        assertThat(batch.get("errorRows").asInt()).as("chỉ dòng đầu đúng").isEqualTo(13);

        load(Who.FOREMAN, "OPENING_PRODUCTION_ORDER", BOTH_ORDERS);
        assertThat(upload(Who.FOREMAN, "OPENING_PRODUCTION_ORDER", BOTH_ORDERS.replace("LSX", "lsx"))
                        .get("errorRows")
                        .asInt())
                .as("số lệnh cũ đã nạp, không phân biệt hoa thường")
                .isEqualTo(2);
        discard(Who.FOREMAN, ORDERS, order("LSX-88"));
        load(
                Who.FOREMAN,
                "OPENING_PRODUCTION_ORDER",
                ORDER_HEADER + "LSX-88,2027-02-01,PX,GHE,90,KHO,KHO,2027-02-28,GO,140\n");
        assertAmount(read(Who.FOREMAN, ORDERS, order("LSX-88")), "quantity", "90");

        create(
                Who.ACCOUNTANT,
                BALANCES,
                body("orgUnitId", org, "docDate", "2027-02-01", "description", "Số dư đầu kỳ"));
        UUID approved = order("LSX-88");
        submit(Who.FOREMAN, ORDERS, approved);
        approve(Who.DIRECTOR, ORDERS, approved, "APPROVED");
        assertThat(upload(Who.ACCOUNTANT, "OPENING_WIP", WIP_HEADER + """
                        LSX-88,154,1000,,
                        LSX-88,154,1000,,
                        LSX-89,154,1000,,
                        KHONG,154,1000,,
                        """)
                        .get("errorRows")
                        .asInt())
                .as("trùng lệnh, lệnh còn nháp, số lệnh lạ")
                .isEqualTo(3);
        assertThat(upload(Who.ACCOUNTANT, "OPENING_WIP", WIP_HEADER + "LSX-88,152,1000,,\n")
                        .get("errorRows")
                        .asInt())
                .isEqualTo(1);
        assertThat(upload(Who.ACCOUNTANT, "OPENING_WIP", WIP_HEADER + "LSX-88,154,0,,\n")
                        .get("errorRows")
                        .asInt())
                .isEqualTo(1);

        // Doanh nghiệp khác dùng lại số lệnh cũ được và chỉ thấy lệnh của mình; thiếu quyền tạo lệnh thì không nhập
        // được.
        users.clear();
        permissions.clear();
        setUpCompany();
        load(Who.FOREMAN, "OPENING_PRODUCTION_ORDER", BOTH_ORDERS);
        assertThat(count("select count(*) from mfg.production_order")).isEqualTo(2);
        assertThat(count("select count(*) from acc.opening_balance_wip_line")).isZero();
        assertThat(rawUpload(Who.SELLER, "OPENING_PRODUCTION_ORDER", BOTH_ORDERS)
                        .getResponse()
                        .getStatus())
                .isEqualTo(403);
    }

    // ---- dựng doanh nghiệp ----

    private void setUpCompany() throws Exception {
        clock.reset();
        registerCompany("gd3o", "Công ty chuyển sổ");
        on("2027-02-03");
        createPeople();
        org = create(
                Who.ADMIN,
                "/api/org-units",
                body("code", "DV1", "name", "Công ty", "unitType", "LEGAL_ENTITY", "taxCode", "0101234567"));
        UUID factory = create(
                Who.ADMIN,
                "/api/org-units",
                body("code", "NM", "name", "Nhà máy", "unitType", "FACTORY", "parentId", org));
        shop = create(
                Who.ADMIN,
                "/api/org-units",
                body("code", "PX", "name", "Phân xưởng", "unitType", "WORKSHOP", "parentId", factory));
        piece = create(Who.ADMIN, "/api/uoms", body("code", "CAI", "name", "Cái", "decimals", 0));
        kilogram = create(Who.ADMIN, "/api/uoms", body("code", "KG", "name", "Kilôgam", "decimals", 3));
        item("GO", "RAW_MATERIAL", kilogram);
        item("PL", "RAW_MATERIAL", kilogram);
        item("KHUNG", "SEMI_FINISHED", piece);
        item("GHE", "FINISHED_GOOD", piece);
        warehouse = create(
                Who.ADMIN,
                "/api/warehouses",
                body("code", "KHO", "name", "Kho", "warehouseType", "STANDARD", "orgUnitId", factory));
        ok(Who.CHIEF, postJson("/api/fiscal-years", "{\"year\":2027}"));
        UUID bom = create(
                Who.FOREMAN,
                "/api/boms",
                body(
                        "itemId",
                        items.get("GHE"),
                        "effectiveFrom",
                        "2027-01-01",
                        "outputQuantity",
                        "1",
                        "lines",
                        List.of(
                                body("kind", "MATERIAL", "itemId", items.get("GO"), "uomId", kilogram, "quantity", "4"),
                                body(
                                        "kind",
                                        "SCRAP",
                                        "itemId",
                                        items.get("PL"),
                                        "uomId",
                                        kilogram,
                                        "quantity",
                                        "0.1",
                                        "estimatedUnitValue",
                                        "10000"))));
        ok(
                Who.FOREMAN,
                postJson("/api/boms/" + bom + "/activate", "{}")
                        .header("If-Match", etag(Who.FOREMAN, "/api/boms", bom)));
    }

    private void item(String code, String type, UUID uom) throws Exception {
        items.put(
                code,
                create(
                        Who.ADMIN,
                        "/api/items",
                        body("code", code, "name", "Mặt hàng " + code, "itemType", type, "baseUomId", uom)));
    }

    // ---- nhập tệp ----

    private MvcResult rawUpload(Who who, String kind, String csv) throws Exception {
        return callAs(
                who,
                post(BATCHES)
                        .param("kind", kind)
                        .param("fileName", kind.toLowerCase(java.util.Locale.ROOT) + ".csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                IMPORT);
    }

    private JsonNode upload(Who who, String kind, String csv) throws Exception {
        MvcResult staged = rawUpload(who, kind, csv);
        assertThat(staged.getResponse().getStatus()).as(content(staged)).isEqualTo(201);
        return tree(staged);
    }

    private void load(Who who, String kind, String csv) throws Exception {
        MvcResult staged = rawUpload(who, kind, csv);
        assertThat(staged.getResponse().getStatus()).as(content(staged)).isEqualTo(201);
        JsonNode batch = tree(staged);
        assertThat(batch.get("errorRows").asInt()).as(batch.toString()).isZero();
        MvcResult committed = callAs(
                who, postJson(BATCHES + "/" + id(batch) + "/commit", "{}").header("If-Match", etag(staged)), IMPORT);
        assertThat(committed.getResponse().getStatus()).as(content(committed)).isEqualTo(200);
    }

    // ---- nghiệp vụ ----

    private UUID order(String openingRef) {
        return inTenant(() -> jdbc.sql("select id from mfg.production_order where lower(opening_ref) = lower(:ref)")
                .param("ref", openingRef)
                .query(UUID.class)
                .single());
    }

    private Map<String, Object> orderBody() {
        return body(
                "orgUnitId",
                shop,
                "docDate",
                "2027-02-01",
                "itemId",
                items.get("GHE"),
                "quantity",
                "500",
                "materialWarehouseId",
                warehouse,
                "receiptWarehouseId",
                warehouse,
                "startDate",
                "2027-02-01",
                "dueDate",
                "2027-02-28",
                "description",
                "Sửa số lượng");
    }

    /** Dòng định mức: "mã số lượng". */
    private List<String> lines(JsonNode order) {
        Map<String, String> codes = new HashMap<>();
        items.forEach((code, item) -> codes.put(item.toString(), code));
        List<String> result = new ArrayList<>();
        for (JsonNode line : order.get("materials")) {
            result.add(codes.get(line.get("itemId").asString()) + " "
                    + plain(new java.math.BigDecimal(
                            line.get("requiredQuantity").asString())));
        }
        return result;
    }

    private UUID materialLine(UUID order, String item) throws Exception {
        for (JsonNode line : read(Who.FOREMAN, ORDERS, order).get("materials")) {
            if (line.get("itemId").asString().equals(items.get(item).toString())) {
                return id(line);
            }
        }
        throw new AssertionError("Lệnh không có vật tư " + item);
    }

    private static Map<String, Object> source(UUID order, String type, UUID line, String quantity) {
        Map<String, Object> request =
                fromSource("PRODUCTION_ORDER", order, "2027-02-20", body("sourceLineId", line, "quantity", quantity));
        request.put("moveType", type);
        return request;
    }

    private void move(UUID order, String type, UUID line, String quantity) throws Exception {
        UUID move = submitted(Who.FOREMAN, MOVES, MOVES + "/from-source", source(order, type, line, quantity));
        approve(Who.KEEPER, MOVES, move, "POSTED");
    }

    /** Bút toán đầu kỳ: "tài-khoản lệnh số-tiền". */
    private List<String> entry(UUID balance, UUID first, UUID second) {
        return inTenant(() -> jdbc.sql("""
                        select l.account_code, l.production_order_id, l.debit - l.credit as net
                        from acc.journal_entry e join acc.journal_line l on l.journal_entry_id = e.id
                        where e.source_type = 'OPENING' and e.source_doc_id = :id
                        """)
                .param("id", balance)
                .query((rs, i) -> {
                    UUID order = rs.getObject(2, UUID.class);
                    String name = order == null ? "-" : order.equals(first) ? "LSX-88" : "LSX-89";
                    assertThat(order == null || order.equals(first) || order.equals(second))
                            .isTrue();
                    return rs.getString(1) + " " + name + " " + plain(rs.getBigDecimal(3));
                })
                .list());
    }
}
