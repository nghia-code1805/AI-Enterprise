package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.MepWorkerIntegrationTest;

/**
 * Cổng GĐ 4: một tháng lương của tám người theo {@code docs/phases/gd4/data/README.md} (14 nghiệp vụ, mục 1–4), từ hợp đồng, công, phiếu báo
 * công đoạn tới bảng lương, bút toán, chi lương, nộp bảo hiểm và thuế, rồi nhân công trên bảng giá thành. Người lập và người duyệt khác nhau,
 * mang quyền của vai trò mẫu. Số mong đợi tính tay ở tài liệu, không lấy từ chương trình.
 */
@MepWorkerIntegrationTest
class Gd4GateIT extends PayrollGateScenario {

    private static final String ORDERS = "/api/production-orders";
    private static final String REPORTS = "/api/operation-reports";
    private static final String LEAVES = "/api/leave-requests";
    private static final String ADVANCES = "/api/salary-advances";
    private static final String COSTING = "/api/costing-runs";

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

    private final Map<String, UUID> products = new HashMap<>();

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
        String indefinite = ",2027-01-01,INDEFINITE,2027-01-01,,";
        contracts(
                "NV01" + indefinite + "TIME,20000000,PROGRESSIVE,Y,Y,Y,\n",
                "NV02" + indefinite + "TIME,30000000,PROGRESSIVE,Y,Y,Y,MEAL=1500000\n",
                "NV03" + indefinite + "TIME,60000000,PROGRESSIVE,Y,Y,Y,\n",
                "NV04" + indefinite + "TIME,10400000,PROGRESSIVE,Y,Y,Y,DUTY=1040000;DILIGENCE=500000\n",
                "NV05" + indefinite + "PIECEWORK,7800000,PROGRESSIVE,Y,Y,Y,DILIGENCE=500000\n",
                "NV06,2027-01-02,INDEFINITE,2027-01-18,,PIECEWORK,7800000,PROGRESSIVE,Y,Y,Y,\n",
                "NV07,2027-01-01,FIXED_TERM,2027-01-01,2027-02-28,TIME,6000000,FLAT,N,N,N,\n",
                "NV08" + indefinite + "TIME,20800000,PROGRESSIVE,Y,Y,Y,\n");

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

        payrollRules();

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

    private void rule(String event, String status) {
        inTenant(() -> jdbc.sql("update acc.posting_rule set status = :status where event_code = :event")
                .param("status", status)
                .param("event", event)
                .update());
    }

    // ---- khẳng định ----

    private void assertSlips(UUID payroll) throws Exception {
        assertThat(slips(payroll)).containsExactlyElementsOf(SLIPS);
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
}
