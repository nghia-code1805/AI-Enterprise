package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.dhatim.fastexcel.reader.CellType;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.web.ApiRequests;

/**
 * Lệnh chuyển tiền trên PostgreSQL thật (ADR 0061). Nội dung tệp và kết quả tự khớp lấy từ số tính tay ở {@code docs/phases/gd5/data}
 * mục 7 và 8: đỏ thì đối chiếu lại số tính tay, không sửa số cho khớp chương trình. Lệnh lương thật nằm ở {@code SalaryPaymentIT}.
 */
class FinanceTransferOrderIT extends BankStatementTestSupport {

    private static final String ORDERS = "/api/transfer-orders";
    private static final Instant FEBRUARY = Instant.parse("2027-02-06T03:00:00Z");
    private static final String STALE = "MEP-FIN-TRANSFER-ORDER-STALE";
    private static final String INVALID = "MEP-FIN-TRANSFER-ORDER-INVALID";
    private static final String INVALID_STATE = "MEP-FIN-TRANSFER-ORDER-INVALID-STATE";
    private static final String SEPARATION = "MEP-FIN-TRANSFER-ORDER-SEPARATION";
    private static final String REASON = "{\"reason\":\"Ngân hàng báo chưa nhận tệp này\"}";

    private static final String[] TREASURY = {
        "finance.transfer-order:read",
        "finance.transfer-order:create",
        "finance.transfer-order:export",
        "finance.payment:read",
        "masterdata.supplier-bank-account:read"
    };
    private static final String[] CHIEF = {
        "finance.transfer-order:read", "finance.transfer-order:cancel", "finance.payment:read"
    };

    private Company company = new Company(
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0),
            new UUID(0, 0));
    private final UUID chief = UUID.randomUUID();
    private Payee steel = new Payee(new UUID(0, 0), new UUID(0, 0));
    private Payee paint = new Payee(new UUID(0, 0), new UUID(0, 0));

    private record Payee(UUID supplier, UUID account) {}

    @BeforeEach
    void suppliers() throws Exception {
        company = company();
        steel = payee("NCC3", "0109990013", "VIETCOMBANK", "0071000123456", "CÔNG TY THÉP ĐÔNG Á");
        paint = payee("NCC4", "0109990014", "TECHCOMBANK", "19012345678901", "CONG TY SON BAC HA");
        clock.setInstant(FEBRUARY);
    }

    @Test
    void theFileAndTheMatchedStatementAreTheHandComputedOnes() throws Exception {
        String receipt =
                approvedReceipt(company, receiptBody(company, company.bank(), "22000000", "2027-02-01", "FT001"));
        String first = approvedPayment(company, company.bank(), "55000000", "2027-02-02");
        String second = approvedPayment(company, company.bank(), "30000000", "2027-02-02");
        String third = pay(steel, "18000000", "Trả tiền thép tấm đợt 1");
        String fourth = pay(paint, "30000000", "Trả tiền sơn/dung môi");
        String salary = asSalary(approvedPayment(company, company.bank(), "23200000", "2027-02-04"));

        String order = idOf(create(third, fourth)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("LCT-2027-000001"))
                .andExpect(jsonPath("$.kind").value("SUPPLIER"))
                .andExpect(jsonPath("$.total").value("48000000"))
                .andExpect(jsonPath("$.lines[0].paymentNo").value("PC-2027-000003"))
                .andReturn());
        create(salary)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("LCT-2027-000002"))
                .andExpect(jsonPath("$.kind").value("PAYROLL"));

        MockHttpServletResponse file = perform(get(exported(order, 1)).with(treasury()));
        assertThat(file.getHeader("Content-Disposition")).contains("LCT-2027-000001-1.xlsx");
        assertThat(file.getHeader("Cache-Control")).contains("no-store");
        List<Row> rows = rows(file);
        assertThat(rows.stream().map(FinanceTransferOrderIT::text))
                .containsExactly(
                        "STT|Số tài khoản|Chủ tài khoản|Ngân hàng|Số tiền|Nội dung",
                        "1|0071000123456|CONG TY THEP DONG A|VIETCOMBANK|18000000"
                                + "|PC-2027-000003 LCT-2027-000001 Tra tien thep tam dot 1",
                        "2|19012345678901|CONG TY SON BAC HA|TECHCOMBANK|30000000"
                                + "|PC-2027-000004 LCT-2027-000001 Tra tien son dung moi");
        assertThat(rows.get(1).getCell(1).getType()).isEqualTo(CellType.STRING);
        assertThat(rows.get(1).getCell(4).getType()).isEqualTo(CellType.NUMBER);

        declareStatementLayout();
        String statement = idOf(mvc.perform(MockMvcRequestBuilders.post(STATEMENTS + "/from-file?cashAccountId="
                                + company.bank()
                                + "&statementNo=SK-02&periodFrom=2027-02-01&periodTo=2027-02-05")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .header(ApiRequests.IDEMPOTENCY_KEY, ApiRequests.newIdempotencyKey())
                        .content(Files.readAllBytes(Path.of("..", "docs", "phases", "gd5", "data", "sao-ke-mau.csv")))
                        .with(company.asAccountant()))
                .andExpect(status().isCreated())
                .andReturn());
        autoMatch(statement)
                .andExpect(jsonPath("$.matched").value(5))
                .andExpect(jsonPath("$.remaining[*].lineNo", containsInAnyOrder(3, 7, 8)));
        List<String> lines = lineIds(company, statement);
        expectMatched(statement, lines.get(0), receipt);
        expectMatched(statement, lines.get(1), first);
        expectMatched(statement, lines.get(3), order);
        expectMatched(statement, lines.get(4), salary);
        expectMatched(statement, lines.get(5), salary);
        mvc.perform(get(STATEMENTS + "/" + statement + "/lines/" + lines.get(2) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].docId").value(second));
    }

    @Test
    void onlyApprovedUnpaidTransfersOfTheAccountFitInAnOrder() throws Exception {
        String approved = pay(steel, "1000000", "Đợt 1");
        String sameAccount = pay(steel, "2000000", "Đợt 2");
        String elsewhere = approvedPayment(company, company.otherBank(), "3000000", "2027-02-03");
        String matched = pay(paint, "4000000", "Đã trả");
        String salary = asSalary(approvedPayment(company, company.bank(), "5000000", "2027-02-03"));
        String insurance = asKind(approvedPayment(company, company.bank(), "6000000", "2027-02-03"), "INSURANCE");
        String draft = idOf(
                mvc.perform(postJson(PAYMENTS, body(steel, "7000000", "Nháp")).with(company.asPaymentMaker()))
                        .andExpect(status().isCreated())
                        .andReturn());
        String statement = importStatement("4000000", line("2027-02-04", "OUT", "4000000", "tra tien", "R1"));
        match(company, statement, lineIds(company, statement).get(0), matched).andExpect(status().isOk());

        mvc.perform(get(ORDERS + "/candidates?cashAccountId=" + company.bank()).with(treasury()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].paymentId", containsInAnyOrder(approved, sameAccount, salary)));
        create(elsewhere, matched, insurance, draft, UUID.randomUUID().toString())
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value(INVALID))
                .andExpect(jsonPath("$.errors.length()").value(5));
        create(approved, sameAccount)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.errors[0].field").value("paymentIds[1]"));
        create(approved, approved).andExpect(status().is(422));
        create(approved, salary)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("đứng riêng")));
        mvc.perform(postJson(ORDERS, orderBody(company.cashBox(), approved)).with(treasury()))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        mvc.perform(postJson(ORDERS, orderBody(company.bank(), approved)).with(user(chief, CHIEF)))
                .andExpect(status().isForbidden());

        create(approved).andExpect(status().isCreated());
        create(approved)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.errors[0].message", containsString("lệnh chuyển tiền khác")));
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "insert into fin.transfer_order_line (id, tenant_id, transfer_order_id, line_no, payment_id, amount,"
                                + " status, version, created_at, created_by, updated_at, updated_by)"
                                + " select gen_random_uuid(), tenant_id, transfer_order_id, 9, payment_id, amount, status, 0,"
                                + " now(), created_by, now(), created_by from fin.transfer_order_line"))
                .as("database chặn lần cuối")
                .isEqualTo("23505");
    }

    @Test
    void twoPeopleCannotPutOnePaymentInTwoOrders() throws Exception {
        String payment = pay(steel, "1000000", "Đợt 1");
        List<Integer> outcomes = Concurrency.runTogether(
                        2,
                        Duration.ofSeconds(30),
                        () -> create(payment).andReturn().getResponse().getStatus())
                .stream()
                .map(Concurrency.Outcome::value)
                .toList();
        assertThat(outcomes).containsExactlyInAnyOrder(201, 422);
        assertThat(count("select count(*) from fin.transfer_order")).isEqualTo(1);
    }

    @Test
    void theFileGoesOnlyToTheExporterWhoApprovedNothingInIt() throws Exception {
        String order = idOf(create(pay(steel, "1000000", "Đợt 1")).andReturn());
        export(order, user(company.approver(), TREASURY))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value(SEPARATION));
        export(
                        order,
                        user(
                                UUID.randomUUID(),
                                "finance.transfer-order:read",
                                "finance.transfer-order:export",
                                "finance.payment:read"))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(ORDERS + "/" + order + "/exports", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.accountant(), TREASURY))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));

        String file = exported(order, 1);
        mvc.perform(get(file).with(treasury())).andExpect(status().isOk());
        mvc.perform(get(file).with(user(UUID.randomUUID(), TREASURY))).andExpect(status().isForbidden());
        clock.setInstant(FEBRUARY.plus(Duration.ofMinutes(16)));
        mvc.perform(get(file).with(treasury()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(INVALID_STATE));

        String again = exported(order, 2);
        declare("CSV", 200, "[]").andExpect(status().isOk());
        mvc.perform(get(again).with(treasury()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(STALE));
        String csv = new String(
                perform(get(exported(order, 3)).with(treasury())).getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(csv)
                .contains("0071000123456,CONG TY THEP DONG A,VIETCOMBANK,1000000,PC-2027-000001 LCT-2027-000001");

        assertThat(count("select count(*) from plt.idempotency_record where request_path like '/api/transfer-orders%'"
                        + " and convert_from(response_body, 'UTF8')"
                        + " like '%0071000123456%'"))
                .as("số tài khoản không nằm lại ở bảng chống gửi trùng")
                .isZero();
        assertThat(count("select count(*) from plt.audit_log where entity_type like 'fin.transfer%'"
                        + " and to_jsonb(audit_log)::text like '%0071000123456%'"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "update fin.transfer_order_export set row_count = 2"))
                .isEqualTo("42501");
    }

    @Test
    void anExportedOrderIsCancelledOnlyBySomeoneElseBeforeTheBankPays() throws Exception {
        String payment = pay(steel, "1000000", "Đợt 1");
        String open = idOf(create(payment).andReturn());
        cancel(open, "{}", user(chief, CHIEF)).andExpect(status().isForbidden());
        cancel(open, "{}", treasury())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        cancel(open, "{}", treasury()).andExpect(status().isConflict());

        String order = idOf(create(payment).andExpect(status().isCreated()).andReturn());
        exported(order, 1);
        cancel(order, REASON, treasury()).andExpect(status().isForbidden());
        cancel(order, "{}", user(chief, CHIEF)).andExpect(status().isBadRequest());
        String[] both = {
            "finance.transfer-order:read",
            "finance.transfer-order:create",
            "finance.transfer-order:cancel",
            "finance.payment:read"
        };
        cancel(order, REASON, user(company.accountant(), both))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value(SEPARATION));
        mvc.perform(postJson(ORDERS + "/" + order + "/cancel", REASON)
                        .header("If-Match", etagOf(ORDERS + "/" + order, treasury()))
                        .with(authentication(TestPrincipals.userWithoutMfa(company.tenant(), chief, both))))
                .andExpect(status().isUnauthorized());
        cancel(order, REASON, user(chief, CHIEF)).andExpect(status().isOk());

        String paid = idOf(create(payment).andExpect(status().isCreated()).andReturn());
        exported(paid, 1);
        String statement = importStatement("1000000", line("2027-02-04", "OUT", "1000000", "LCT-2027-000003", "R1"));
        autoMatch(statement).andExpect(jsonPath("$.matched").value(1));
        cancel(paid, REASON, user(chief, CHIEF))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(INVALID_STATE));
        export(paid, treasury()).andExpect(status().isConflict());
    }

    @Test
    void theOrderTellsEachViewerWhatTheyCannotDoAndWhy() throws Exception {
        String order = idOf(create(pay(steel, "1000000", "Đợt 1"), pay(paint, "2000000", "Đợt 1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.exportBlockedReason").isEmpty())
                .andExpect(jsonPath("$.cancelBlockedReason").isEmpty())
                .andReturn());
        String path = ORDERS + "/" + order;
        mvc.perform(get(path).with(user(company.approver(), TREASURY)))
                .andExpect(jsonPath("$.exportBlockedReason", containsString("đã duyệt phiếu PC-2027-000001")))
                .andExpect(jsonPath("$.cancelBlockedReason").isEmpty());

        exported(order, 1);
        mvc.perform(get(path).with(treasury()))
                .andExpect(jsonPath("$.exportBlockedReason").isEmpty())
                .andExpect(jsonPath("$.cancelBlockedReason", containsString("đã xuất tệp")))
                .andExpect(jsonPath("$.failBlockedReason", containsString("đã xuất tệp")));
        mvc.perform(get(path).with(user(chief, CHIEF)))
                .andExpect(jsonPath("$.cancelBlockedReason").isEmpty())
                .andExpect(jsonPath("$.failBlockedReason").isEmpty());

        String statement = importStatement("3000000", line("2027-02-04", "OUT", "3000000", "LCT-2027-000001", "R1"));
        autoMatch(statement).andExpect(jsonPath("$.matched").value(1));
        mvc.perform(get(path).with(user(chief, CHIEF)))
                .andExpect(jsonPath("$.exportBlockedReason", containsString("sao kê đã khớp")))
                .andExpect(jsonPath("$.cancelBlockedReason", containsString("sao kê đã khớp")))
                .andExpect(jsonPath("$.failBlockedReason", containsString("sao kê đã khớp")));
        mvc.perform(get(STATEMENTS + "/" + statement + "/lines").with(company.asAccountant()))
                .andExpect(jsonPath("$.items[0].matchedDocNo").value("LCT-2027-000001"));
    }

    @Test
    void aPaymentTheBankDidNotPayMovesToAnotherOrder() throws Exception {
        String first = pay(steel, "1000000", "Đợt 1");
        String second = pay(paint, "2000000", "Đợt 1");
        String order = idOf(create(first, second).andReturn());
        String line = json.readTree(
                        perform(get(ORDERS + "/" + order).with(treasury())).getContentAsString())
                .path("lines")
                .path(1)
                .path("id")
                .asString();
        fail(order, line, user(chief, CHIEF)).andExpect(status().isConflict());
        exported(order, 1);
        fail(order, line, treasury()).andExpect(status().isForbidden());
        fail(order, line, user(chief, CHIEF))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value("1000000"))
                .andExpect(jsonPath("$.lines[1].status").value("FAILED"));
        fail(order, line, user(chief, CHIEF)).andExpect(status().isConflict());
        create(second).andExpect(status().isCreated());

        String statement = importStatement(
                "3000000",
                line("2027-02-04", "OUT", "1000000", "tra lo", "R1"),
                line("2027-02-04", "OUT", "2000000", "tra rieng", "R2"));
        List<String> lines = lineIds(company, statement);
        match(company, statement, lines.get(1), order).andExpect(status().is(422));
        match(company, statement, lines.get(0), order).andExpect(status().isOk());
    }

    @Test
    void theOrderAndItsPaymentsAreNeverBothMatched() throws Exception {
        String first = pay(steel, "1000000", "Đợt 1");
        String second = pay(paint, "2000000", "Đợt 1");
        String order = idOf(create(first, second).andReturn());
        String statement = importStatement(
                "6000000",
                line("2027-02-04", "OUT", "3000000", "ca lo", "R1"),
                line("2027-02-04", "OUT", "1000000", "rieng", "R2"),
                line("2027-02-04", "OUT", "2000000", "PC-2027-000002 LCT-2027-000001", "R3"));
        List<String> lines = lineIds(company, statement);
        match(company, statement, lines.get(0), order)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("chưa xuất tệp")));
        exported(order, 1);

        match(company, statement, lines.get(0), order).andExpect(status().isOk());
        match(company, statement, lines.get(1), first)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("LCT-2027-000001")));
        autoMatch(statement)
                .andExpect(jsonPath("$.matched").value(0))
                .andExpect(jsonPath("$.remaining[1].reason").value("ALREADY_MATCHED"));

        mvc.perform(postJson(STATEMENTS + "/" + statement + "/lines/" + lines.get(0) + "/reset", "{}")
                        .header("If-Match", lineEtag(company, statement, lines.get(0)))
                        .with(company.asAccountant()))
                .andExpect(status().isOk());
        autoMatch(statement).andExpect(jsonPath("$.matched").value(1));
        expectMatched(statement, lines.get(2), second);
        match(company, statement, lines.get(0), order)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("đã khớp riêng")));
    }

    @Test
    void anAccountChangedAfterApprovalIsReportedButNotUsed() throws Exception {
        String order = idOf(create(pay(steel, "1000000", "Đợt 1")).andReturn());
        String account = "/api/suppliers/" + steel.supplier() + "/bank-accounts/" + steel.account();
        RequestPostProcessor manager = user(company.maker(), BANK_MANAGER);
        mvc.perform(put(account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", etagOf(account, manager))
                        .content("{\"bankName\":\"VIETCOMBANK\",\"accountNo\":\"9999999999\","
                                + "\"accountHolder\":\"CONG TY THEP DONG A\",\"status\":\"ACTIVE\"}")
                        .with(manager))
                .andExpect(status().isOk());

        String file = export(order, treasury())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.changedAccounts[0]").value("PC-2027-000001"))
                .andReturn()
                .getResponse()
                .getHeader("Location");
        assertThat(text(rows(perform(get(String.valueOf(file)).with(treasury())))
                        .get(1)))
                .contains("0071000123456")
                .doesNotContain("9999999999");
    }

    @Test
    void theLayoutDecidesColumnsLimitsAndBankCodes() throws Exception {
        String path = CASH + "/" + company.bank() + "/transfer-layout";
        mvc.perform(get(path).with(company.as(CASH_MANAGER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.contentMaxLength").value(200))
                .andExpect(jsonPath("$.columns.length()").value(6));
        String order = idOf(create(pay(steel, "1000000", "Đợt 1"), pay(paint, "2000000", "Đợt 1"))
                .andReturn());

        String columns = "{\"title\":\"Mã NH\",\"field\":\"BANK_CODE\"},";
        layout("\"0\"", layoutBody("XLSX", 20, 1000, columns, "[{\"bankName\":\"Vietcombank\",\"code\":\"203\"}]"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""));
        export(order, treasury())
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].message", containsString("TECHCOMBANK")));
        String codes =
                "[{\"bankName\":\"Vietcombank\",\"code\":\"203\"},{\"bankName\":\"techcombank\",\"code\":\"310\"}]";
        layout("\"0\"", layoutBody("XLSX", 20, 1000, columns, codes)).andExpect(status().isConflict());
        layout("\"1\"", layoutBody("XLSX", 20, 1000, columns, codes)).andExpect(status().isOk());
        assertThat(text(rows(perform(get(exported(order, 1)).with(treasury()))).get(2)))
                .isEqualTo("310|19012345678901|CONG TY SON BAC HA|TECHCOMBANK|2000000|PC-2027-000002 LCT-2");

        layout("\"2\"", layoutBody("XLSX", 200, 1, "", "[]")).andExpect(status().isOk());
        export(order, treasury()).andExpect(status().is(422)).andExpect(jsonPath("$.detail", containsString("vượt 1")));
        layout("\"3\"", layoutBody("XLSX", 200, 10, "{\"title\":\"X\",\"field\":\"AMOUNT\"},", "[]"))
                .andExpect(status().isBadRequest());
        layout("\"3\"", layoutBody("XLSX", 10, 10, "", "[]")).andExpect(status().isBadRequest());
        layout("\"3\"", layoutBody("XLSX", 200, 10, "", codes.replace("techcombank", "VIETCOMBANK")))
                .andExpect(status().isBadRequest());
        mvc.perform(get(CASH + "/" + company.cashBox() + "/transfer-layout").with(company.as(CASH_MANAGER)))
                .andExpect(status().is(422));
    }

    @Test
    void payrollStaffSeeOnlyPayrollOrdersAndOtherTenantsSeeNothing() throws Exception {
        String supplier = idOf(create(pay(steel, "1000000", "Đợt 1")).andReturn());
        String payroll = idOf(create(asSalary(approvedPayment(company, company.bank(), "2000000", "2027-02-03")))
                .andReturn());
        exported(supplier, 1);
        declare("CSV", 200, "[]").andExpect(status().isOk());
        RequestPostProcessor hr =
                user(UUID.randomUUID(), "finance.transfer-order:read", "finance.transfer-order:export");
        mvc.perform(get(ORDERS).with(hr))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(payroll))
                .andExpect(jsonPath("$.items[0].total").value("2000000"));
        mvc.perform(get(ORDERS + "?status=EXPORTED&cashAccountId=" + company.bank())
                        .with(treasury()))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(supplier));
        mvc.perform(get(ORDERS + "/" + supplier).with(hr)).andExpect(status().isNotFound());
        mvc.perform(postJson(ORDERS + "/" + supplier + "/exports", "{}")
                        .header("If-Match", "\"0\"")
                        .with(hr))
                .andExpect(status().isNotFound());
        export(payroll, treasury()).andExpect(status().isForbidden());

        UUID other = TenantFixtures.TENANT_B;
        mvc.perform(get(ORDERS + "/" + supplier)
                        .with(authentication(TestPrincipals.user(other, UUID.randomUUID(), TREASURY))))
                .andExpect(status().isNotFound());
        for (String table :
                List.of("transfer_order", "transfer_order_line", "transfer_order_export", "transfer_layout")) {
            assertThat(count("select count(*) from fin." + table)).as(table).isPositive();
            assertThat(AsTenantUser.count(
                            MepPostgres.APP,
                            other,
                            "select count(*) from fin." + table + " where tenant_id = '" + company.tenant() + "'"))
                    .as(table)
                    .isZero();
        }
    }

    // ---- Dữ liệu

    private Payee payee(String code, String tax, String bank, String accountNo, String holder) throws Exception {
        UUID supplier = partner(company, "suppliers", code, tax, "supplier");
        clock.setInstant(LONG_AGO);
        String account = idOf(mvc.perform(postJson(
                                "/api/suppliers/" + supplier + "/bank-accounts",
                                "{\"bankName\":\"" + bank + "\",\"accountNo\":\"" + accountNo
                                        + "\",\"accountHolder\":\"" + holder + "\"}")
                        .with(user(company.maker(), BANK_MANAGER)))
                .andExpect(status().isCreated())
                .andReturn());
        clock.setInstant(NOW);
        return new Payee(supplier, UUID.fromString(account));
    }

    private String body(Payee payee, String amount, String description) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"2027-02-03\",\"cashAccountId\":\""
                + company.bank() + "\",\"supplierId\":\"" + payee.supplier()
                + "\",\"payeeName\":\"Bên bán\",\"supplierBankAccountId\":\"" + payee.account() + "\",\"amount\":\""
                + amount + "\",\"description\":\"" + description + "\",\"lines\":[]}";
    }

    private String pay(Payee payee, String amount, String description) throws Exception {
        return approvedPayment(company, body(payee, amount, description));
    }

    private static String asSalary(String payment) {
        return asKind(payment, "SALARY");
    }

    /** Đổi loại phiếu thẳng trong database: loại phiếu là thứ lệnh xét, không cần dựng cả bảng lương. */
    private static String asKind(String payment, String kind) {
        assertThat(MepPostgres.jdbcAsSuperuser()
                        .update(
                                "update fin.payment set kind = ?, payable_id = case when ? = 'SALARY' then gen_random_uuid() end,"
                                        + " period_month = case when ? = 'INSURANCE' then date '2027-01-01' end,"
                                        + " social_insurance = case when ? = 'INSURANCE' then amount end,"
                                        + " health_insurance = case when ? = 'INSURANCE' then 0 end,"
                                        + " unemployment_insurance = case when ? = 'INSURANCE' then 0 end,"
                                        + " union_fee = case when ? = 'INSURANCE' then 0 end,"
                                        + " income_tax = case when ? = 'INSURANCE' then 0 end,"
                                        + " supplier_id = null, supplier_bank_account_id = null, payee_bank_name = null,"
                                        + " payee_account_no = null, payee_account_holder = null, payee_changed_at = null"
                                        + " where id = ?::uuid",
                                kind,
                                kind,
                                kind,
                                kind,
                                kind,
                                kind,
                                kind,
                                kind,
                                payment))
                .isEqualTo(1);
        return payment;
    }

    private String importStatement(String opening, String... lines) throws Exception {
        return importStatement(
                company,
                statement(company.bank(), "SK-1", opening, "0", lines)
                        .replace("2026-05-01", "2027-02-01")
                        .replace("2026-05-31", "2027-02-28"));
    }

    private RequestPostProcessor user(UUID id, String... permissions) {
        return authentication(TestPrincipals.user(company.tenant(), id, permissions));
    }

    private RequestPostProcessor treasury() {
        return user(company.accountant(), TREASURY);
    }

    private long count(String sql) {
        return AsTenantUser.count(MepPostgres.APP, company.tenant(), sql);
    }

    // ---- Thao tác

    private static String orderBody(UUID cash, String... payments) {
        return "{\"cashAccountId\":\"" + cash + "\",\"orderDate\":\"2027-02-03\",\"paymentIds\":["
                + List.of(payments).stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(",")) + "]}";
    }

    private ResultActions create(String... payments) throws Exception {
        return mvc.perform(postJson(ORDERS, orderBody(company.bank(), payments)).with(treasury()));
    }

    private ResultActions export(String order, RequestPostProcessor user) throws Exception {
        return mvc.perform(postJson(ORDERS + "/" + order + "/exports", "{}")
                .header("If-Match", etagOf(ORDERS + "/" + order, treasury()))
                .with(user));
    }

    /** Xuất và trả đường tải tệp. */
    private String exported(String order, int exportNo) throws Exception {
        return String.valueOf(export(order, treasury())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.exportNo").value(exportNo))
                .andReturn()
                .getResponse()
                .getHeader("Location"));
    }

    private ResultActions cancel(String order, String body, RequestPostProcessor user) throws Exception {
        return mvc.perform(postJson(ORDERS + "/" + order + "/cancel", body)
                .header("If-Match", etagOf(ORDERS + "/" + order, treasury()))
                .with(user));
    }

    private ResultActions fail(String order, String line, RequestPostProcessor user) throws Exception {
        return mvc.perform(postJson(ORDERS + "/" + order + "/lines/" + line + "/fail", REASON)
                .header("If-Match", etagOf(ORDERS + "/" + order, treasury()))
                .with(user));
    }

    private ResultActions declare(String format, int contentMaxLength, String codes) throws Exception {
        return layout("\"0\"", layoutBody(format, contentMaxLength, 1000, "", codes));
    }

    private ResultActions layout(String ifMatch, String body) throws Exception {
        return mvc.perform(put(CASH + "/" + company.bank() + "/transfer-layout")
                .contentType(MediaType.APPLICATION_JSON)
                .header("If-Match", ifMatch)
                .content(body)
                .with(company.as(CASH_MANAGER)));
    }

    private static String layoutBody(String format, int content, int maxRows, String extraColumn, String codes) {
        return "{\"fileFormat\":\"" + format + "\",\"columns\":[" + extraColumn
                + "{\"title\":\"TK\",\"field\":\"ACCOUNT_NO\"},{\"title\":\"Ten\",\"field\":\"ACCOUNT_HOLDER\"},"
                + "{\"title\":\"NH\",\"field\":\"BANK_NAME\"},{\"title\":\"Tien\",\"field\":\"AMOUNT\"},"
                + "{\"title\":\"ND\",\"field\":\"CONTENT\"}],\"contentMaxLength\":" + content + ",\"maxRows\":"
                + maxRows
                + ",\"bankCodes\":" + codes + "}";
    }

    private void declareStatementLayout() throws Exception {
        mvc.perform(put(CASH + "/" + company.bank() + "/statement-layout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content("""
                                {"dateColumn":"Ngày giao dịch","descriptionColumns":["Diễn giải"],
                                 "refColumn":"Số tham chiếu","balanceColumn":"Số dư","debitColumn":"Ghi nợ",
                                 "creditColumn":"Ghi có","dateFormat":"DMY_SLASH","thousandsSeparator":"COMMA",
                                 "csvDelimiter":"COMMA"}
                                """)
                        .with(company.as(CASH_MANAGER)))
                .andExpect(status().isOk());
    }

    private ResultActions autoMatch(String statement) throws Exception {
        return mvc.perform(postJson(STATEMENTS + "/" + statement + "/auto-match", "{}")
                        .with(company.asAccountant()))
                .andExpect(status().isOk());
    }

    private void expectMatched(String statement, String line, String docId) throws Exception {
        mvc.perform(get(STATEMENTS + "/" + statement + "/lines/" + line).with(company.asAccountant()))
                .andExpect(jsonPath("$.matchedDocId").value(docId));
    }

    private MockHttpServletResponse perform(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
    }

    private static List<Row> rows(MockHttpServletResponse file) throws Exception {
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(file.getContentAsByteArray()))) {
            return workbook.getFirstSheet().read();
        }
    }

    private static String text(Row row) {
        return row.stream()
                .map(cell -> cell.getType() == CellType.NUMBER
                        ? ((BigDecimal) cell.getValue()).toPlainString()
                        : cell.getText())
                .collect(Collectors.joining("|"));
    }
}
