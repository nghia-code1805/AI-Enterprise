package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Nền chung của test cổng có tính lương: vùng lương, khoản lương, nhân viên, hợp đồng, bảng công, bảng lương và phiếu chi của bộ số liệu GĐ 4. */
abstract class PayrollGateScenario extends GateScenario {

    static final String CONTRACTS = "/api/contracts";
    static final String SHEETS = "/api/timesheets";
    static final String PAYROLLS = "/api/payrolls";
    static final String PAYOUTS = "/api/salary-payouts";
    static final String PAYMENTS = "/api/payments";
    static final LocalDate MONTH = LocalDate.parse("2027-01-01");

    /** Mục 3: thu nhập, miễn thuế, bảo hiểm, thu nhập tính thuế, thuế, tạm ứng, thực nhận, doanh nghiệp đóng. */
    static final List<String> SLIPS = List.of(
            "NV01 20000000 0 2100000 2400000 120000 0 17780000 4700000",
            "NV02 36500000 1200000 3150000 10450000 545000 0 32805000 7050000",
            "NV03 60000000 0 5407000 26693000 2169300 0 52423700 11985000",
            "NV04 14960000 3960000 1201200 0 0 0 13758800 2688400",
            "NV05 10014286 214286 819000 0 0 0 9195286 1833000",
            "NV06 5400000 0 0 0 0 0 5400000 0",
            "NV07 6000000 0 0 6000000 600000 0 5400000 0",
            "NV08 28300000 6000000 2184000 4616000 230800 2000000 23885200 4888000");

    final Map<String, UUID> units = new HashMap<>();
    final Map<String, UUID> people = new HashMap<>();
    final Map<UUID, String> names = new HashMap<>();
    UUID cash;
    UUID bank;

    /** Vùng lương, ngày lễ và bốn khoản lương của bộ số liệu GĐ 4. */
    void payrollRules() throws Exception {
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
    }

    /** Từng phiếu lương, cùng dạng với {@code SLIPS}. */
    List<String> slips(UUID payroll) throws Exception {
        List<String> actual = new ArrayList<>();
        for (JsonNode slip : items(Who.HR, PAYROLLS + "/" + payroll + "/payslips?size=100")) {
            StringBuilder row = new StringBuilder(slip.get("employeeCode").asString());
            for (String field : List.of(
                    "gross", "exempt", "employeeInsurance", "taxable", "incomeTax", "advance", "net", "employerCost")) {
                row.append(' ').append(plain(amount(slip, field)));
            }
            actual.add(row.toString());
        }
        return actual;
    }

    UUID cashAccount(String code, String kind, String ledger) throws Exception {
        Map<String, Object> account =
                body("code", code, "name", "Quỹ " + code, "kind", kind, "ledgerAccountCode", ledger, "orgUnitId", org);
        if ("BANK".equals(kind)) {
            account.putAll(body("bankName", "Ngân hàng mẫu", "bankAccountNo", "0011002200"));
        }
        return create(Who.ACCOUNTANT, "/api/cash-accounts", account);
    }

    void component(String code, String appliesTo, String formula, Object... content) throws Exception {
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

    void employee(String code, String unit, String costGroup, String hireDate) throws Exception {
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

    void dependents(String employee, String... taxCodes) throws Exception {
        for (String taxCode : taxCodes) {
            create(Who.HR, "/api/employees/" + people.get(employee) + "/dependents", dependent(taxCode));
        }
    }

    static Map<String, Object> dependent(String taxCode) {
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

    /** Nhập bằng mẫu, trình và duyệt một lần. */
    void contracts(String... rows) throws Exception {
        load(
                Who.HR,
                "CONTRACT",
                "employee_code,doc_date,contract_type,effective_from,end_date,wage_type,wage,tax_method,"
                        + "social_insurance,health_insurance,unemployment_insurance,allowances\n"
                        + String.join("", rows));
        ok(Who.HR, postJson(CONTRACTS + "/submit-batch", text(batch())));
        Map<String, Object> waiting = batch();
        assertRefused(
                callAs(Who.HR, postJson(CONTRACTS + "/approve-batch", text(waiting)), "hr.contract:approve"),
                "MEP-PLT-SELF-APPROVAL");
        JsonNode approved = ok(Who.HR_MANAGER, postJson(CONTRACTS + "/approve-batch", text(waiting)));
        assertThat(approved).hasSize(rows.length);
        approved.forEach(
                contract -> assertThat(contract.get("status").asString()).isEqualTo("APPROVED"));
    }

    Map<String, Object> batch() throws Exception {
        List<Object> items = new ArrayList<>();
        for (JsonNode contract : items(Who.HR, CONTRACTS + "?size=100")) {
            items.add(
                    body("id", id(contract), "version", contract.get("version").asLong()));
        }
        return body("items", items);
    }

    void post(String unit, List<Object> lines) throws Exception {
        UUID sheet = submitted(Who.HR, SHEETS, sheet(unit, lines));
        approve(Who.HR_MANAGER, SHEETS, sheet, "POSTED");
    }

    Map<String, Object> sheet(String unit, List<Object> lines) {
        return body("orgUnitId", units.get(unit), "workMonth", MONTH, "docDate", "2027-01-31", "lines", lines);
    }

    /** Mỗi ngày làm việc từ ngày {@code from} 8 giờ và {@code overtime} giờ làm thêm, nghỉ lễ 01/01; {@code special} thay dòng của ngày đó. */
    List<Object> days(String employee, int from, String overtime, Map<String, Map<String, Object>> special) {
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
    UUID newPayroll() throws Exception {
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

    UUID calculated(UUID payroll) throws Exception {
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

    Map<String, Object> payment(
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

    static Map<String, Object> contribution(String si, String hi, String ui, String union, String tax) {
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
    UUID pay(Map<String, Object> request) throws Exception {
        UUID payment = submitted(Who.ACCOUNTANT, PAYMENTS, request);
        approve(Who.CHIEF, PAYMENTS, payment, "APPROVED");
        drain();
        assertStatus(Who.ACCOUNTANT, PAYMENTS, payment, "POSTED");
        return payment;
    }

    Map<String, String> balances() {
        Map<String, String> balances = ledgerBalances();
        balances.values().removeIf("0"::equals);
        return balances;
    }
}
