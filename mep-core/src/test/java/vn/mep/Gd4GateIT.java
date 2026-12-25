package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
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
 * Cổng GĐ 4: một tháng lương của tám người theo {@code docs/phases/gd4/data/README.md} (14 nghiệp vụ, mục 1–4), từ hợp đồng, công, phiếu báo
 * công đoạn tới bảng lương, bút toán, chi lương, nộp bảo hiểm và thuế, rồi nhân công trên bảng giá thành. Người lập và người duyệt khác nhau,
 * mang quyền của vai trò mẫu. Số mong đợi tính tay ở tài liệu, không lấy từ chương trình.
 */
@MepWorkerIntegrationTest
class Gd4GateIT extends GateScenario {

    private static final String ORDERS = "/api/production-orders";
    private static final String REPORTS = "/api/operation-reports";
    private static final String CONTRACTS = "/api/contracts";
    private static final String LEAVES = "/api/leave-requests";
    private static final String SHEETS = "/api/timesheets";
    private static final String PAYROLLS = "/api/payrolls";
    private static final String ADVANCES = "/api/salary-advances";
    private static final String PAYOUTS = "/api/salary-payouts";
    private static final String PAYMENTS = "/api/payments";
    private static final String COSTING = "/api/costing-runs";
    private static final LocalDate MONTH = LocalDate.parse("2027-01-01");

    /** Mục 3: thu nhập, miễn thuế, bảo hiểm, thu nhập tính thuế, thuế, tạm ứng, thực nhận, doanh nghiệp đóng. */
    private static final List<String> SLIPS = List.of(
            "NV01 20000000 0 2100000 2400000 120000 0 17780000 4700000",
            "NV02 36500000 1200000 3150000 10450000 545000 0 32805000 7050000",
            "NV03 60000000 0 5407000 26693000 2169300 0 52423700 11985000",
            "NV04 14960000 3960000 1201200 0 0 0 13758800 2688400",
            "NV05 10014286 214286 819000 0 0 0 9195286 1833000",
            "NV06 5400000 0 0 0 0 0 5400000 0",
            "NV07 6000000 0 0 6000000 600000 0 5400000 0",
            "NV08 28300000 6000000 2184000 4616000 230800 2000000 23885200 4888000");

    /** Mục 4: HR-PAY theo tài khoản, đơn vị, lệnh. */
    private static final List<String> WAGES = List.of(
            "622 PX1 L1 5000000",
            "622 PX1 L3 1000000",
            "622 PX2 L2 8400000",
            "622 PX1 - 15974286",
            "622 PX2 - 28300000",
            "6271 PX1 - 60000000",
            "6411 KD - 36500000",
            "6421 HC - 26000000",
            "334 -181174286");

    /** Mục 4: HR-INS. */
    private static final List<String> INSURANCE = List.of(
            "622 PX1 - 4521400",
            "622 PX2 - 4888000",
            "6271 PX1 - 11985000",
            "6411 KD - 7050000",
            "6421 HC - 4700000",
            "334 18526300",
            "3383 -35863200",
            "3384 -6328800",
            "3386 -3000800",
            "3382 -2812800",
            "3335 -3665100");

    /** Mục 4: số dư cuối tháng, trước giá thành; tài khoản khác đều bằng 0. */
    private static final Map<String, String> BALANCES = Map.of(
            "111", "4600000",
            "112", "281081314",
            "622", "68083686",
            "6271", "71985000",
            "6411", "43550000",
            "6421", "30700000",
            "41111", "-500000000");

    private final Map<String, UUID> units = new HashMap<>();
    private final Map<String, UUID> people = new HashMap<>();
    private final Map<String, UUID> products = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private UUID cash;
    private UUID bank;

    @Test
    void oneMonthOfPayrollRunsFromTheContractsToTheLastPayment() throws Exception {
        // Trước khi đặt đồng hồ sang 2027 (xem Gd2GateIT).
        registerCompany("gd4", "Công ty mẫu GĐ 4");
        on("2027-01-02");
        setUpCompany();

        // 1. Góp vốn, rút tiền mặt.
        voucher("2027-01-02", "Góp vốn", org, line("112", "500000000", null), line("41111", "-500000000", null));
        voucher("2027-01-02", "Rút quỹ", org, line("111", "10000000", null), line("112", "-10000000", null));

        // 2. Tám hợp đồng.
        contracts();

        // 3. Ba lệnh.
        on("2027-01-04");
        UUID l1 = productionOrder("L1", "PX1", "GHE", "600");
        UUID l3 = productionOrder("L3", "PX1", "GHE", "100");
        UUID l2 = productionOrder("L2", "PX2", "BAN", "840");

        // 4. Tạm ứng của NV08.
        on("2027-01-15");
        UUID advance = submitted(
                Who.HR,
                ADVANCES,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-01-15",
                        "method",
                        "BANK",
                        "lines",
                        List.of(body("employeeId", people.get("NV08"), "amount", "2000000"))));
        approve(Who.HR_MANAGER, ADVANCES, advance, "APPROVED");
        UUID advancePaid = pay(payment("SALARY_ADVANCE", bank, "2027-01-15", "2000000", "payableId", advance));
        assertEntry("PAYMENT", advancePaid, "334 2000000", "112 -2000000");

        // 5. Báo công đoạn.
        on("2027-01-30");
        report("PX1", "CA1", work(l1, "NV05", "150", "500"), work(l3, "NV05", "50", "100"));
        report("PX2", "CA1", work(l2, "NV05", "10", "300"), work(l2, "NV06", "96", "540"));

        // 6, 7. Đơn nghỉ và bảng công.
        timekeeping();

        // 8. Bảng lương: tính, người phụ thuộc đổi sau khi tính, tính lại.
        UUID payroll = calculated(newPayroll());
        assertSlips(payroll);
        String dependents = "/api/employees/" + people.get("NV01") + "/dependents";
        UUID extra = create(Who.HR, dependents, dependent("8000000009"));
        MvcResult stale = call(Who.HR, postJson(PAYROLLS + "/" + payroll + "/submit", "{}"));
        assertRefused(stale, "MEP-HR-PAYROLL-STALE");
        discard(Who.HR, dependents, extra);
        calculated(payroll);
        assertSlips(payroll);

        // 9. Hai cấp duyệt; HR-PAY ghi sổ mà HR-INS chưa thì bảng lương còn ở "đã duyệt".
        submit(Who.HR, PAYROLLS, payroll);
        approve(Who.HR_MANAGER, PAYROLLS, payroll, "PENDING_APPROVAL");
        approve(Who.DIRECTOR, PAYROLLS, payroll, "APPROVED");
        rule("HR-INS", "INACTIVE");
        drain();
        assertThat(entry(payroll, "HR-PAY")).containsExactlyInAnyOrderElementsOf(WAGES);
        assertStatus(Who.HR, PAYROLLS, payroll, "APPROVED");
        rule("HR-INS", "ACTIVE");
        UUID waiting = inTenant(() -> jdbc.sql("select id from acc.posting_event where status = 'ERROR'")
                .query(UUID.class)
                .single());
        String events = "/api/posting-events";
        ok(
                Who.CHIEF,
                postJson(events + "/" + waiting + "/retry", "{}").header("If-Match", etag(Who.CHIEF, events, waiting)));
        assertThat(entry(payroll, "HR-INS")).containsExactlyInAnyOrderElementsOf(INSURANCE);
        assertStatus(Who.HR, PAYROLLS, payroll, "POSTED");

        // 10. Báo thêm công đoạn cho người đã có lương.
        on("2027-01-31");
        refused(
                Who.FOREMAN,
                Who.DIRECTOR,
                REPORTS,
                REPORTS,
                reportBody("PX1", "CA2", work(l1, "NV05", "8", "10")),
                "MEP-HR-PAYROLL-CLOSED");

        // 11. Đảo, rồi lập, tính và duyệt lại.
        UUID reversal = id(ok(Who.HR, postJson(PAYROLLS + "/" + payroll + "/reverse", "{}")));
        submit(Who.HR, PAYROLLS, reversal);
        approve(Who.HR_MANAGER, PAYROLLS, reversal, "PENDING_APPROVAL");
        approve(Who.DIRECTOR, PAYROLLS, reversal, "APPROVED");
        drain();
        assertStatus(Who.HR, PAYROLLS, reversal, "POSTED");
        assertThat(balances())
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("111", "10000000", "112", "488000000", "334", "2000000", "41111", "-500000000"));
        UUID second = calculated(newPayroll());
        assertSlips(second);
        submit(Who.HR, PAYROLLS, second);
        approve(Who.HR_MANAGER, PAYROLLS, second, "PENDING_APPROVAL");
        approve(Who.DIRECTOR, PAYROLLS, second, "APPROVED");
        drain();
        assertStatus(Who.HR, PAYROLLS, second, "POSTED");
        assertThat(entry(second, "HR-PAY")).containsExactlyInAnyOrderElementsOf(WAGES);
        assertThat(entry(second, "HR-INS")).containsExactlyInAnyOrderElementsOf(INSURANCE);

        payAndContribute(second);

        // Mục 4: nhân công trên bảng giá thành, tiêu thức giờ công.
        on("2027-02-03");
        UUID run = create(Who.ACCOUNTANT, COSTING, body("orgUnitId", org, "year", 2027, "month", 1));
        JsonNode costing = ok(Who.ACCOUNTANT, get(COSTING + "/" + run));
        assertThat(costing.get("unitsWithoutPayroll")).isEmpty();
        List<String> labor = new ArrayList<>();
        for (JsonNode sheet : costing.get("sheets")) {
            labor.add(names.get(UUID.fromString(sheet.get("productionOrderId").asString())) + " "
                    + plain(amount(sheet, "laborCost")));
        }
        assertThat(labor).containsExactlyInAnyOrder("L1 20371765", "L3 6123921", "L2 41588000");
        List<String> shared = new ArrayList<>();
        for (JsonNode part : ok(Who.ACCOUNTANT, get(COSTING + "/" + run + "/allocations"))) {
            if ("622".equals(part.get("accountCode").asString())) {
                shared.add(
                        names.get(UUID.fromString(part.get("productionOrderId").asString())) + " "
                                + plain(amount(part, "amount")));
            }
        }
        assertThat(shared).containsExactlyInAnyOrder("L1 15371765", "L3 5123921", "L2 33188000");

        assertThat(count("select count(*) from acc.posting_event where status <> 'POSTED'"))
                .as("không sự kiện nào nằm ở hàng đợi lỗi")
                .isZero();
        integrityJob.run();
        assertThat(count("select count(*) from plt.document_integrity_issue"))
                .as("mã băm của mọi chứng từ đã ghi sổ còn khớp")
                .isZero();
    }

    /** Nghiệp vụ 12–14: hai đợt chi, bảo hiểm, thuế và đối chiếu. */
    private void payAndContribute(UUID payroll) throws Exception {
        UUID byBank = create(Who.HR, PAYOUTS, body("payrollId", payroll, "method", "BANK"));
        UUID byCash = create(Who.HR, PAYOUTS, body("payrollId", payroll, "method", "CASH"));
        assertThat(read(Who.HR, PAYOUTS, byBank).get("lines")).hasSize(7);
        assertThat(read(Who.HR, PAYOUTS, byCash).get("lines")).hasSize(1);
        refused(
                Who.ACCOUNTANT,
                Who.CHIEF,
                PAYMENTS,
                PAYMENTS,
                payment("SALARY", bank, "2027-02-02", "155247986", "payableId", byBank),
                "MEP-FIN-PAYROLL-DATE");
        Map<String, Object> transfer = payment("SALARY", bank, "2027-01-31", "155247986", "payableId", byBank);
        UUID transferred = submitted(Who.ACCOUNTANT, PAYMENTS, transfer);
        refused(Who.ACCOUNTANT, Who.CHIEF, PAYMENTS, PAYMENTS, transfer, "MEP-HR-PAYABLE-NOT-OPEN");
        approve(Who.CHIEF, PAYMENTS, transferred, "APPROVED");
        drain();
        assertEntry("PAYMENT", transferred, "334 155247986", "112 -155247986");
        UUID handed = pay(payment("SALARY", cash, "2027-01-31", "5400000", "payableId", byCash));
        assertEntry("PAYMENT", handed, "334 5400000", "111 -5400000");

        refused(
                Who.ACCOUNTANT,
                Who.CHIEF,
                PAYMENTS,
                PAYMENTS,
                payment(
                        "INSURANCE",
                        bank,
                        "2027-01-31",
                        "48005601",
                        "contribution",
                        contribution("35863201", "6328800", "3000800", "2812800", "0")),
                "MEP-FIN-PAYMENT-INVALID");
        UUID insurance = pay(payment(
                "INSURANCE",
                bank,
                "2027-01-31",
                "48005600",
                "contribution",
                contribution("35863200", "6328800", "3000800", "2812800", "0")));
        assertEntry(
                "PAYMENT", insurance, "3383 35863200", "3384 6328800", "3386 3000800", "3382 2812800", "112 -48005600");
        UUID tax = pay(payment(
                "INCOME_TAX",
                bank,
                "2027-01-31",
                "3665100",
                "contribution",
                contribution("0", "0", "0", "0", "3665100")));
        assertEntry("PAYMENT", tax, "3335 3665100", "112 -3665100");

        JsonNode reconciled = ok(Who.ACCOUNTANT, get("/api/payroll-reconciliation?date=2027-01-31"));
        assertThat(reconciled.get("matched").asBoolean())
                .as(reconciled.toString())
                .isTrue();
        assertThat(reconciled.get("accounts")).hasSize(6);
        for (JsonNode account : reconciled.get("accounts")) {
            assertAmount(account, "ledgerBalance", "0");
            assertAmount(account, "payrollBalance", "0");
        }
        assertThat(balances()).containsExactlyInAnyOrderEntriesOf(BALANCES);
    }

    // ---- dựng doanh nghiệp ----

    private void setUpCompany() throws Exception {
        createPeople();
        org = unit("DV1", "LEGAL_ENTITY", null);
        units.put("DV1", org);
        units.put("HC", unit("HC", "DEPARTMENT", org));
        units.put("KD", unit("KD", "DEPARTMENT", org));
        UUID factory = unit("NM", "FACTORY", org);
        units.put("PX1", unit("PX1", "WORKSHOP", factory));
        units.put("PX2", unit("PX2", "WORKSHOP", factory));
        ok(Who.CHIEF, postJson("/api/fiscal-years", "{\"year\":2027}"));
        bank = cashAccount("NH", "BANK", "112");
        cash = cashAccount("TM", "CASH", "111");

        ok(
                Who.HR,
                postJson(
                        "/api/wage-regions",
                        text(body("orgUnitId", org, "region", "I", "effectiveFrom", "2026-01-01"))));
        ok(Who.HR, postJson("/api/holidays", text(body("holidayDate", "2027-01-01", "name", "Tết Dương lịch"))));
        component("MEAL", "CONTRACT", "AMOUNT", "taxTreatment", "EXEMPT_UP_TO", "exemptParam", "pit.exempt.meal");
        component(
                "DUTY",
                "CONTRACT",
                "AMOUNT * PAID_DAYS / STANDARD_DAYS",
                "taxTreatment",
                "TAXABLE",
                "insurable",
                true,
                "overtimeBase",
                true);
        component("DILIGENCE", "CONTRACT", "IF(UNPAID_DAYS = 0, AMOUNT, 0)", "taxTreatment", "TAXABLE");
        component("SALES_BONUS", "INPUT", "AMOUNT", "taxTreatment", "TAXABLE");

        employee("NV01", "HC", "ADMIN", "2026-01-01");
        employee("NV02", "KD", "SALES", "2026-01-01");
        employee("NV03", "PX1", "WORKSHOP", "2026-01-01");
        employee("NV04", "PX1", "DIRECT_LABOR", "2026-01-01");
        employee("NV05", "PX1", "DIRECT_LABOR", "2026-01-01");
        employee("NV06", "PX2", "DIRECT_LABOR", "2027-01-18");
        employee("NV07", "HC", "ADMIN", "2027-01-01");
        employee("NV08", "PX2", "DIRECT_LABOR", "2026-01-01");
        dependents("NV02", "8000000001");
        dependents("NV03", "8000000002", "8000000003");

        UUID piece = create(Who.ADMIN, "/api/uoms", body("code", "CAI", "name", "Cái", "decimals", 0));
        UUID wood = item("GO", "RAW_MATERIAL", piece);
        for (String product : List.of("GHE", "BAN")) {
            UUID made = item(product, "FINISHED_GOOD", piece);
            products.put(product, made);
            UUID center = create(
                    Who.FOREMAN,
                    "/api/work-centers",
                    body(
                            "code",
                            "TT-" + product,
                            "name",
                            "Tổ " + product,
                            "orgUnitId",
                            units.get("GHE".equals(product) ? "PX1" : "PX2")));
            activate(
                    "/api/boms",
                    body(
                            "itemId",
                            made,
                            "effectiveFrom",
                            "2027-01-01",
                            "outputQuantity",
                            "1",
                            "lines",
                            List.of(body("kind", "MATERIAL", "itemId", wood, "uomId", piece, "quantity", "1"))));
            activate(
                    "/api/routings",
                    body(
                            "itemId",
                            made,
                            "effectiveFrom",
                            "2027-01-01",
                            "operations",
                            List.of(body("name", "Lắp", "workCenterId", center, "pieceRate", "10000"))));
        }
        units.put(
                "KHO",
                create(
                        Who.ADMIN,
                        "/api/warehouses",
                        body("code", "KHO", "name", "Kho", "warehouseType", "STANDARD", "orgUnitId", factory)));
    }

    private UUID cashAccount(String code, String kind, String ledger) throws Exception {
        Map<String, Object> account =
                body("code", code, "name", "Quỹ " + code, "kind", kind, "ledgerAccountCode", ledger, "orgUnitId", org);
        if ("BANK".equals(kind)) {
            account.putAll(body("bankName", "Ngân hàng mẫu", "bankAccountNo", "0011002200"));
        }
        return create(Who.ACCOUNTANT, "/api/cash-accounts", account);
    }

    private void component(String code, String appliesTo, String formula, Object... content) throws Exception {
        UUID component = create(
                Who.HR,
                "/api/pay-components",
                body("code", code, "name", code, "kind", "EARNING", "appliesTo", appliesTo, "printOrder", 10));
        Map<String, Object> version = body("effectiveFrom", "2027-01-01", "formula", formula);
        version.putAll(body(content));
        String versions = "/api/pay-components/" + component + "/versions";
        MvcResult created = call(Who.HR, postJson(versions, text(version)));
        assertThat(created.getResponse().getStatus()).as(content(created)).isEqualTo(201);
        ok(
                Who.HR,
                postJson(versions + "/" + id(tree(created)) + "/activate", "{}").header("If-Match", etag(created)));
    }

    private void employee(String code, String unit, String costGroup, String hireDate) throws Exception {
        UUID id = create(
                Who.HR,
                "/api/employees",
                body(
                        "code",
                        code,
                        "fullName",
                        "Nhân viên " + code,
                        "orgUnitId",
                        units.get(unit),
                        "costGroup",
                        costGroup,
                        "hireDate",
                        hireDate));
        people.put(code, id);
        // NV06 nhận tiền mặt nên không khai tài khoản.
        if (!"NV06".equals(code)) {
            create(
                    Who.HR,
                    "/api/employees/" + id + "/bank-accounts",
                    body(
                            "bankName",
                            "Ngân hàng mẫu",
                            "accountNo",
                            "00110022" + code.substring(2),
                            "accountHolder",
                            code));
        }
    }

    private void dependents(String employee, String... taxCodes) throws Exception {
        for (String taxCode : taxCodes) {
            create(Who.HR, "/api/employees/" + people.get(employee) + "/dependents", dependent(taxCode));
        }
    }

    private static Map<String, Object> dependent(String taxCode) {
        return body(
                "fullName",
                "Người phụ thuộc " + taxCode,
                "relationship",
                "CHILD",
                "taxCode",
                taxCode,
                "fromMonth",
                "2027-01-01");
    }

    private UUID item(String code, String type, UUID uom) throws Exception {
        return create(
                Who.ADMIN,
                "/api/items",
                body("code", code, "name", "Mặt hàng " + code, "itemType", type, "baseUomId", uom));
    }

    private void activate(String base, Map<String, Object> request) throws Exception {
        UUID version = create(Who.FOREMAN, base, request);
        ok(
                Who.FOREMAN,
                postJson(base + "/" + version + "/activate", "{}")
                        .header("If-Match", etag(Who.FOREMAN, base, version)));
    }

    // ---- nghiệp vụ ----

    /** Nhập bằng mẫu, trình và duyệt một lần. */
    private void contracts() throws Exception {
        String indefinite = ",2027-01-01,INDEFINITE,2027-01-01,,";
        load(
                Who.HR,
                "CONTRACT",
                "employee_code,doc_date,contract_type,effective_from,end_date,wage_type,wage,tax_method,"
                        + "social_insurance,health_insurance,unemployment_insurance,allowances\n"
                        + "NV01" + indefinite + "TIME,20000000,PROGRESSIVE,Y,Y,Y,\n"
                        + "NV02" + indefinite + "TIME,30000000,PROGRESSIVE,Y,Y,Y,MEAL=1500000\n"
                        + "NV03" + indefinite + "TIME,60000000,PROGRESSIVE,Y,Y,Y,\n"
                        + "NV04" + indefinite + "TIME,10400000,PROGRESSIVE,Y,Y,Y,DUTY=1040000;DILIGENCE=500000\n"
                        + "NV05" + indefinite + "PIECEWORK,7800000,PROGRESSIVE,Y,Y,Y,DILIGENCE=500000\n"
                        + "NV06,2027-01-02,INDEFINITE,2027-01-18,,PIECEWORK,7800000,PROGRESSIVE,Y,Y,Y,\n"
                        + "NV07,2027-01-01,FIXED_TERM,2027-01-01,2027-02-28,TIME,6000000,FLAT,N,N,N,\n"
                        + "NV08" + indefinite + "TIME,20800000,PROGRESSIVE,Y,Y,Y,\n");
        ok(Who.HR, postJson(CONTRACTS + "/submit-batch", text(batch())));
        Map<String, Object> waiting = batch();
        assertRefused(
                callAs(Who.HR, postJson(CONTRACTS + "/approve-batch", text(waiting)), "hr.contract:approve"),
                "MEP-PLT-SELF-APPROVAL");
        JsonNode approved = ok(Who.HR_MANAGER, postJson(CONTRACTS + "/approve-batch", text(waiting)));
        assertThat(approved).hasSize(8);
        approved.forEach(
                contract -> assertThat(contract.get("status").asString()).isEqualTo("APPROVED"));
    }

    private Map<String, Object> batch() throws Exception {
        List<Object> items = new ArrayList<>();
        for (JsonNode contract : items(Who.HR, CONTRACTS + "?size=100")) {
            items.add(
                    body("id", id(contract), "version", contract.get("version").asLong()));
        }
        return body("items", items);
    }

    private UUID productionOrder(String name, String shop, String item, String quantity) throws Exception {
        UUID id = submitted(
                Who.FOREMAN,
                ORDERS,
                body(
                        "orgUnitId",
                        units.get(shop),
                        "docDate",
                        "2027-01-04",
                        "itemId",
                        products.get(item),
                        "quantity",
                        quantity,
                        "materialWarehouseId",
                        units.get("KHO"),
                        "receiptWarehouseId",
                        units.get("KHO"),
                        "startDate",
                        "2027-01-04",
                        "dueDate",
                        "2027-02-28",
                        "description",
                        "Sản xuất " + name));
        approve(Who.DIRECTOR, ORDERS, id, "APPROVED");
        names.put(id, name);
        return id;
    }

    private Map<String, Object> work(UUID order, String employee, String hours, String good) throws Exception {
        return body(
                "operationId",
                id(read(Who.FOREMAN, ORDERS, order).get("operations").get(0)),
                "employeeId",
                people.get(employee),
                "laborHours",
                hours,
                "goodQuantity",
                good,
                "rejectedQuantity",
                "0");
    }

    private Map<String, Object> reportBody(String shop, String shift, Object... lines) {
        return body("orgUnitId", units.get(shop), "docDate", "2027-01-30", "shift", shift, "lines", List.of(lines));
    }

    private void report(String shop, String shift, Object... lines) throws Exception {
        UUID report = submitted(Who.FOREMAN, REPORTS, reportBody(shop, shift, lines));
        approve(Who.DIRECTOR, REPORTS, report, "POSTED");
    }

    /** Đơn nghỉ của NV04 và bốn bảng công theo mục 2. */
    private void timekeeping() throws Exception {
        UUID nv04 = people.get("NV04");
        create(
                Who.HR,
                "/api/leave-entitlements",
                body("employeeId", nv04, "year", 2027, "entitledDays", "12", "openingUsedDays", "0"));

        Map<String, Map<String, Object>> special = new HashMap<>();
        special.put("2027-01-01", body("overtimeDayHours", "8", "leaveType", "HOLIDAY", "leaveDays", "1"));
        special.put("2027-01-10", body("overtimeDayHours", "8"));
        special.put("2027-01-11", body("leaveType", "ANNUAL", "leaveDays", "1"));
        special.put("2027-01-12", body("leaveType", "UNPAID", "leaveDays", "1"));
        special.put("2027-01-13", body("workHours", "8", "overtimeDayHours", "4", "overtimeNightHours", "2"));
        special.put("2027-01-14", body("workHours", "8", "overtimeDayHours", "3"));
        special.put("2027-01-15", body("workHours", "8", "overtimeDayHours", "3"));
        special.put("2027-01-18", body("workHours", "8", "overtimeNightHours", "4"));
        special.put("2027-01-20", body("workHours", "8", "nightHours", "8"));
        special.put("2027-01-21", body("workHours", "8", "nightHours", "8"));
        List<Object> px1 = days("NV03", 1, "0", Map.of());
        px1.addAll(days("NV04", 1, "0", special));
        Map<String, Map<String, Object>> evenings = new HashMap<>();
        for (int day = 4; day <= 8; day++) {
            evenings.put("2027-01-0" + day, body("workHours", "8", "overtimeDayHours", "2"));
        }
        px1.addAll(days("NV05", 1, "0", evenings));
        on("2027-01-31");
        UUID sheet = create(Who.HR, SHEETS, sheet("PX1", px1));
        assertRefused(call(Who.HR, postJson(SHEETS + "/" + sheet + "/submit", "{}")), "MEP-HR-TIMESHEET-INVALID");
        leave(nv04, "ANNUAL", "2027-01-11");
        leave(nv04, "UNPAID", "2027-01-12");
        submit(Who.HR, SHEETS, sheet);
        approve(Who.HR_MANAGER, SHEETS, sheet, "POSTED");

        List<Object> office = days("NV01", 1, "0", Map.of());
        office.addAll(days("NV07", 1, "0", Map.of()));
        post("HC", office);
        post("KD", days("NV02", 1, "0", Map.of()));
        List<Object> px2 = days("NV06", 18, "0", Map.of());
        px2.addAll(days("NV08", 1, "2", Map.of()));
        post("PX2", px2);
    }

    private void leave(UUID employee, String type, String day) throws Exception {
        UUID leave = submitted(
                Who.HR,
                LEAVES,
                body(
                        "docDate",
                        "2027-01-30",
                        "employeeId",
                        employee,
                        "leaveType",
                        type,
                        "fromDate",
                        day,
                        "toDate",
                        day,
                        "days",
                        "1"));
        approve(Who.HR_MANAGER, LEAVES, leave, "APPROVED");
    }

    private void post(String unit, List<Object> lines) throws Exception {
        UUID sheet = submitted(Who.HR, SHEETS, sheet(unit, lines));
        approve(Who.HR_MANAGER, SHEETS, sheet, "POSTED");
    }

    private Map<String, Object> sheet(String unit, List<Object> lines) {
        return body("orgUnitId", units.get(unit), "workMonth", MONTH, "docDate", "2027-01-31", "lines", lines);
    }

    /** Mỗi ngày làm việc từ ngày {@code from} 8 giờ và {@code overtime} giờ làm thêm, nghỉ lễ 01/01; {@code special} thay dòng của ngày đó. */
    private List<Object> days(String employee, int from, String overtime, Map<String, Map<String, Object>> special) {
        List<Object> lines = new ArrayList<>();
        for (LocalDate day = MONTH.withDayOfMonth(from); day.getMonthValue() == 1; day = day.plusDays(1)) {
            Map<String, Object> content = special.get(day.toString());
            if (content == null && day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                continue;
            }
            if (content == null) {
                content = day.equals(MONTH)
                        ? body("leaveType", "HOLIDAY", "leaveDays", "1")
                        : body("workHours", "8", "overtimeDayHours", overtime);
            }
            Map<String, Object> line = body("employeeId", people.get(employee), "workDate", day);
            line.putAll(content);
            lines.add(line);
        }
        return lines;
    }

    /** Bảng lương nháp của tháng với thưởng doanh số của NV02. */
    private UUID newPayroll() throws Exception {
        UUID payroll =
                create(Who.HR, PAYROLLS, body("orgUnitId", org, "payMonth", "2027-01-01", "payDate", "2027-01-31"));
        ok(
                Who.HR,
                put(PAYROLLS + "/" + payroll + "/inputs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(text(body(
                                "inputs",
                                List.of(body(
                                        "employeeId",
                                        people.get("NV02"),
                                        "componentCode",
                                        "SALES_BONUS",
                                        "amount",
                                        "5000000")))))
                        .header("If-Match", etag(Who.HR, PAYROLLS, payroll)));
        return payroll;
    }

    private UUID calculated(UUID payroll) throws Exception {
        ok(
                Who.HR,
                postJson(PAYROLLS + "/" + payroll + "/calculate", "{}")
                        .header("If-Match", etag(Who.HR, PAYROLLS, payroll)));
        drain();
        JsonNode done = read(Who.HR, PAYROLLS, payroll);
        assertThat(done.get("calcStatus").asString()).isEqualTo("DONE");
        for (JsonNode issue : ok(Who.HR, get(PAYROLLS + "/" + payroll + "/issues"))) {
            assertThat(issue.get("severity").asString()).as(issue.toString()).isEqualTo("WARNING");
        }
        return payroll;
    }

    private Map<String, Object> payment(
            String kind, UUID account, String day, String amount, String detailName, Object detail) {
        return body(
                "orgUnitId",
                org,
                "docDate",
                day,
                "cashAccountId",
                account,
                "kind",
                kind,
                "payeeName",
                "Người nhận",
                "amount",
                amount,
                "description",
                "Chi " + kind,
                "lines",
                List.of(),
                detailName,
                detail);
    }

    private static Map<String, Object> contribution(String si, String hi, String ui, String union, String tax) {
        return body(
                "month",
                MONTH,
                "socialInsurance",
                si,
                "healthInsurance",
                hi,
                "unemploymentInsurance",
                ui,
                "unionFee",
                union,
                "incomeTax",
                tax);
    }

    /** Kế toán lập, kế toán trưởng duyệt, bộ hạch toán ghi sổ. */
    private UUID pay(Map<String, Object> request) throws Exception {
        UUID payment = submitted(Who.ACCOUNTANT, PAYMENTS, request);
        approve(Who.CHIEF, PAYMENTS, payment, "APPROVED");
        drain();
        assertStatus(Who.ACCOUNTANT, PAYMENTS, payment, "POSTED");
        return payment;
    }

    private void rule(String event, String status) {
        inTenant(() -> jdbc.sql("update acc.posting_rule set status = :status where event_code = :event")
                .param("status", status)
                .param("event", event)
                .update());
    }

    // ---- khẳng định ----

    private void assertSlips(UUID payroll) throws Exception {
        List<String> actual = new ArrayList<>();
        for (JsonNode slip : items(Who.HR, PAYROLLS + "/" + payroll + "/payslips?size=100")) {
            StringBuilder row = new StringBuilder(slip.get("employeeCode").asString());
            for (String field : List.of(
                    "gross", "exempt", "employeeInsurance", "taxable", "incomeTax", "advance", "net", "employerCost")) {
                row.append(' ').append(plain(amount(slip, field)));
            }
            actual.add(row.toString());
        }
        assertThat(actual).containsExactlyElementsOf(SLIPS);
        JsonNode total = read(Who.CHIEF, PAYROLLS, payroll);
        assertAmount(total, "gross", "181174286");
        assertAmount(total, "employeeInsurance", "14861200");
        assertAmount(total, "incomeTax", "3665100");
        assertAmount(total, "net", "160647986");
        assertAmount(total, "employerCost", "33144400");
    }

    /** Dòng bút toán của bảng lương theo sự kiện: tài khoản chi phí kèm đơn vị và lệnh, tài khoản khác chỉ số hiệu. */
    private List<String> entry(UUID payroll, String event) {
        Map<UUID, String> codes = new HashMap<>();
        units.forEach((code, unit) -> codes.put(unit, code));
        return inTenant(() -> jdbc.sql("""
                        select l.account_code, case when l.account_code like '6%' then l.org_unit_id end as unit,
                               l.production_order_id, sum(l.debit - l.credit) as amount
                        from acc.posting_event p join acc.journal_line l on l.journal_entry_id = p.journal_entry_id
                        where p.event_code = :event and p.document_id = :payroll
                        group by 1, 2, 3
                        """)
                .param("event", event)
                .param("payroll", payroll)
                .query((rs, i) -> {
                    UUID unit = rs.getObject("unit", UUID.class);
                    UUID order = rs.getObject("production_order_id", UUID.class);
                    BigDecimal amount = rs.getBigDecimal("amount");
                    return rs.getString("account_code")
                            + (unit == null
                                    ? ""
                                    : " " + codes.get(unit) + " " + (order == null ? "-" : names.get(order)))
                            + " " + plain(amount);
                })
                .list());
    }

    private Map<String, String> balances() {
        Map<String, String> balances = ledgerBalances();
        balances.values().removeIf("0"::equals);
        return balances;
    }
}
