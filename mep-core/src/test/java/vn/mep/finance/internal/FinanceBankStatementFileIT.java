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

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.web.ApiRequests;

/**
 * Khai mẫu tệp sao kê, nạp tệp và tự khớp trên PostgreSQL thật. Tệp mẫu, phiếu có sẵn và kết quả đúng lấy từ số tính tay ở
 * {@code docs/phases/gd5/data} mục 7: đỏ thì đối chiếu lại số tính tay, không sửa số cho khớp chương trình.
 */
class FinanceBankStatementFileIT extends BankStatementTestSupport {

    private static final String LAYOUT = """
            {"dateColumn":"Ngày giao dịch","descriptionColumns":["Diễn giải"],"refColumn":"Số tham chiếu",
             "balanceColumn":"Số dư","debitColumn":"Ghi nợ","creditColumn":"Ghi có","dateFormat":"DMY_SLASH",
             "thousandsSeparator":"COMMA","csvDelimiter":"COMMA"}
            """;

    private static final String NO_BALANCE_LAYOUT = LAYOUT.replace("\"balanceColumn\":\"Số dư\",", "");

    private static final String HEADER = "Ngày giao dịch,Số tham chiếu,Ghi nợ,Ghi có,Diễn giải\n";

    @BeforeEach
    void february() {
        clock.setInstant(Instant.parse("2027-02-06T03:00:00Z"));
    }

    @Test
    void theSampleFileIsPreviewedImportedAndMatchedToTheHandComputedResult() throws Exception {
        Company company = company();
        clock.setInstant(Instant.parse("2027-02-06T03:00:00Z"));
        declare(company, LAYOUT, "\"0\"").andExpect(status().isOk());
        String receipt =
                approvedReceipt(company, receiptBody(company, company.bank(), "22000000", "2027-02-01", "ft001"));
        String first = approvedPayment(company, company.bank(), "55000000", "2027-02-02");
        String second = approvedPayment(company, company.bank(), "30000000", "2027-02-02");
        approvedPayment(company, company.bank(), "18000000", "2027-02-03");
        String fourth = approvedPayment(company, company.bank(), "30000000", "2027-02-03");
        String salary = salaryPayment(company, "23200000", "2027-02-04");

        upload("/file-preview?cashAccountId=" + company.bank(), sample(), company.asAccountant())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionCount").value(8))
                .andExpect(jsonPath("$.skippedRows").value(1))
                .andExpect(jsonPath("$.totalIn").value("22015000"))
                .andExpect(jsonPath("$.totalOut").value("156211000"))
                .andExpect(jsonPath("$.openingBalance").value("500000000"))
                .andExpect(jsonPath("$.closingBalance").value("365804000"))
                .andExpect(jsonPath("$.lines[0].row").value(5))
                .andExpect(jsonPath("$.errors.length()").value(0));
        assertThat(statementCount(company)).as("đọc thử không ghi").isZero();

        String id =
                idOf(upload(fromFile(company, "SK-02", "2027-02-01", "2027-02-05"), sample(), company.asAccountant())
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.lineCount").value(8))
                        .andExpect(jsonPath("$.unmatchedCount").value(8))
                        .andExpect(jsonPath("$.openingBalance").value("500000000"))
                        .andExpect(jsonPath("$.closingBalance").value("365804000"))
                        .andReturn());

        autoMatch(company, id, company.asAccountant())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(4))
                .andExpect(jsonPath("$.remaining[*].lineNo", containsInAnyOrder(3, 4, 7, 8)))
                .andExpect(jsonPath("$.remaining[0].reason").value("NO_REFERENCE"));
        List<String> lines = lineIds(company, id);
        expectMatched(company, id, lines.get(0), receipt, "AUTO");
        expectMatched(company, id, lines.get(1), first, "AUTO");
        expectMatched(company, id, lines.get(4), salary, "AUTO");
        expectMatched(company, id, lines.get(5), salary, "AUTO");
        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lines.get(2) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$[*].docId", containsInAnyOrder(second, fourth)));
        match(company, id, lines.get(2), second).andExpect(status().isOk());
        expectMatched(company, id, lines.get(2), second, "MANUAL");

        autoMatch(company, id, company.asAccountant())
                .andExpect(jsonPath("$.matched").value(0))
                .andExpect(jsonPath("$.remaining.length()").value(3));

        upload(fromFile(company, "SK-02B", "2027-02-01", "2027-02-05"), sample(), company.asAccountant())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-DUPLICATE"))
                .andExpect(jsonPath("$.detail", containsString("Tệp này đã được nạp")));
        String tail = sample().lines()
                .filter(line -> !line.matches(".*FT00[1-5].*"))
                .reduce("", (all, line) -> all + line + "\n");
        upload(fromFile(company, "SK-02C", "2027-02-04", "2027-02-05"), tail, company.asAccountant())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("FT006")));
        assertThat(statementCount(company)).isEqualTo(1);
    }

    @Test
    void aBrokenFileImportsNothingAndListsEveryProblem() throws Exception {
        Company company = company();
        declare(company, LAYOUT, "\"0\"").andExpect(status().isOk());
        String missing =
                sample().lines().filter(line -> !line.contains("FT003")).reduce("", (all, line) -> all + line + "\n");

        upload("/file-preview?cashAccountId=" + company.bank(), missing, company.asAccountant())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("rows[7]"));
        upload(fromFile(company, "SK-X", "2027-02-01", "2027-02-04"), missing, company.asAccountant())
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-INVALID"))
                .andExpect(jsonPath("$.errors.length()").value(3))
                .andExpect(jsonPath("$.errors[1].field").value("rows[10]"))
                .andExpect(jsonPath("$.errors[1].message", containsString("ngoài kỳ")));
        upload(
                        fromFile(company, "SK-X", "2027-02-01", "2027-02-05") + "&openingBalance=1",
                        sample(),
                        company.asAccountant())
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("500000000")));
        assertThat(statementCount(company)).isZero();
    }

    @Test
    void withoutABalanceColumnTheBalancesMustBeEntered() throws Exception {
        Company company = company();
        declare(company, NO_BALANCE_LAYOUT, "\"0\"").andExpect(status().isOk());
        String file = HEADER + "01/02/2027,A1,,\"1,000\",thu\n";
        String url = fromFile(company, "SK-NB", "2027-02-01", "2027-02-01");

        upload(url, file, company.asAccountant())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("openingBalance"));
        upload(url + "&openingBalance=5&closingBalance=1006", file, company.asAccountant())
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-INVALID"));
        upload(url + "&openingBalance=5&closingBalance=1005", file, company.asAccountant())
                .andExpect(status().isCreated());
    }

    @Test
    void anExcelFileIsReadByItsContentType() throws Exception {
        Company company = company();
        declare(company, NO_BALANCE_LAYOUT, "\"0\"").andExpect(status().isOk());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "test", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Sao kê");
            String[] titles = HEADER.strip().split(",");
            for (int i = 0; i < titles.length; i++) {
                sheet.value(0, i, titles[i]);
            }
            sheet.value(1, 0, LocalDate.of(2027, 2, 1));
            sheet.style(1, 0).format("dd/MM/yyyy").set();
            sheet.value(1, 1, "X1");
            sheet.value(1, 3, 1000);
            sheet.value(1, 4, "thu");
        }

        mvc.perform(MockMvcRequestBuilders.post(STATEMENTS + "/file-preview?cashAccountId=" + company.bank())
                        .contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                        .header(ApiRequests.IDEMPOTENCY_KEY, ApiRequests.newIdempotencyKey())
                        .content(out.toByteArray())
                        .with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors.length()").value(0))
                .andExpect(jsonPath("$.lines[0].txDate").value("2027-02-01"))
                .andExpect(jsonPath("$.lines[0].amount").value("1000"));
    }

    @Test
    void filesWithoutReferencesMayNotOverlapAnImportedPeriod() throws Exception {
        Company company = company();
        declare(company, NO_BALANCE_LAYOUT, "\"0\"").andExpect(status().isOk());
        String balances = "&openingBalance=0&closingBalance=1000";
        upload(
                        fromFile(company, "SK-A", "2027-02-01", "2027-02-03") + balances,
                        HEADER + "01/02/2027,,,\"1,000\",một\n",
                        company.asAccountant())
                .andExpect(status().isCreated());

        upload(
                        fromFile(company, "SK-B", "2027-02-03", "2027-02-05") + balances,
                        HEADER + "03/02/2027,R1,,\"1,000\",hai\n",
                        company.asAccountant())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-DUPLICATE"))
                .andExpect(jsonPath("$.detail", containsString("SK-A")));
        upload(
                        fromFile(company, "SK-C", "2027-02-04", "2027-02-05") + balances,
                        HEADER + "04/02/2027,,,\"1,000\",ba\n",
                        company.asAccountant())
                .andExpect(status().isCreated());
    }

    @Test
    void theLayoutIsVersionedValidatedAndTenantPrivate() throws Exception {
        Company company = company();
        String path = CASH + "/" + company.bank() + "/statement-layout";
        RequestPostProcessor manager = company.as(CASH_MANAGER);
        mvc.perform(get(path).with(manager)).andExpect(status().isNotFound());
        upload("/file-preview?cashAccountId=" + company.bank(), sample(), company.asAccountant())
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));

        declare(company, LAYOUT, "\"0\"").andExpect(status().isOk()).andExpect(header().string("ETag", "\"1\""));
        declare(company, LAYOUT, "\"0\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
        declare(company, LAYOUT.replace("DMY_SLASH", "DMY_DASH"), "\"1\"")
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""));
        mvc.perform(get(path).with(manager))
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.dateFormat").value("DMY_DASH"))
                .andExpect(jsonPath("$.descriptionColumns[0]").value("Diễn giải"));
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        company.tenant(),
                        "select count(*) from plt.audit_log where entity_type = 'fin.statement_layout'"))
                .isEqualTo(2);

        declare(company, LAYOUT.replace("\"debitColumn\":\"Ghi nợ\",", ""), "\"2\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("amountColumn"));
        declare(company, LAYOUT.replace("\"Ghi có\"", "\" GHI  NỢ\""), "\"2\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("columns"));
        mvc.perform(layout(CASH + "/" + company.cashBox() + "/statement-layout", LAYOUT, "\"0\"")
                        .with(manager))
                .andExpect(status().is(422));
        mvc.perform(layout(path, LAYOUT, "\"2\"").with(company.as("finance.cash-account:read")))
                .andExpect(status().isForbidden());

        UUID other = TenantFixtures.TENANT_B;
        mvc.perform(get(path).with(authentication(TestPrincipals.user(other, UUID.randomUUID(), CASH_MANAGER))))
                .andExpect(status().isNotFound());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "select count(*) from fin.statement_layout" + " where cash_account_id = '" + company.bank()
                                + "'"))
                .isZero();
    }

    @Test
    void autoMatchLeavesEveryUncertainLineWithItsReason() throws Exception {
        Company company = company();
        String numbered = docNo(company, approvedPayment(company, company.bank(), "1000", "2027-02-01"));
        String other = docNo(company, approvedPayment(company, company.otherBank(), "2000", "2027-02-01"));
        String twice = docNo(company, approvedPayment(company, company.bank(), "3000", "2027-02-01"));
        approvedReceipt(company, receiptBody(company, company.bank(), "4000", "2027-02-01", "SAME"));
        approvedReceipt(company, receiptBody(company, company.bank(), "4000", "2027-02-02", "SAME"));
        String id = importStatement(
                company,
                statement(
                                company.bank(),
                                "SK-R",
                                "20000",
                                "8000",
                                line("2027-02-02", "OUT", "999", numbered, "1"),
                                line("2027-02-02", "OUT", "2000", other, "2"),
                                line("2027-02-02", "OUT", "3000", twice, "3"),
                                line("2027-02-02", "OUT", "3000", twice, "4"),
                                line("2027-02-02", "OUT", "1001", numbered + " " + twice, "5"),
                                line("2027-02-02", "OUT", "1000", numbered + "2", "6"),
                                line("2027-02-02", "OUT", "5000", "PC-2027-999999", "7"),
                                line("2027-02-02", "IN", "4000", "khach tra", "SAME"))
                        .replace("2026-05-01", "2027-02-01")
                        .replace("2026-05-31", "2027-02-28"));

        autoMatch(company, id, company.asAccountant())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(0))
                .andExpect(jsonPath("$.remaining[0].reason").value("AMOUNT_DIFFERS"))
                .andExpect(jsonPath("$.remaining[1].reason").value("OTHER_CASH_ACCOUNT"))
                .andExpect(jsonPath("$.remaining[2].reason").value("AMBIGUOUS"))
                .andExpect(jsonPath("$.remaining[3].reason").value("AMBIGUOUS"))
                .andExpect(jsonPath("$.remaining[4].reason").value("AMBIGUOUS"))
                .andExpect(jsonPath("$.remaining[5].reason").value("NO_REFERENCE"))
                .andExpect(jsonPath("$.remaining[6].reason").value("DOCUMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.remaining[7].reason").value("AMBIGUOUS"));
        autoMatch(company, id, company.as("finance.bank-statement:update", "finance.receipt:read"))
                .andExpect(jsonPath("$.remaining[0].reason").value("NO_PERMISSION"))
                .andExpect(jsonPath("$.remaining[7].reason").value("AMBIGUOUS"));
        autoMatch(company, id, company.as("finance.bank-statement:read")).andExpect(status().isForbidden());
    }

    @Test
    void aSalaryPaymentTakesManyLinesUpToItsAmount() throws Exception {
        Company company = company();
        String salary = salaryPayment(company, "10000", "2027-02-01");
        String number = docNo(company, salary);
        String id = importStatement(
                company,
                statement(
                                company.bank(),
                                "SK-L",
                                "20000",
                                "4000",
                                line("2027-02-02", "OUT", "6000", number, "1"),
                                line("2027-02-02", "OUT", "5000", number, "2"),
                                line("2027-02-02", "OUT", "4000", "luong", "3"),
                                line("2027-02-02", "OUT", "1000", "phi", "4"))
                        .replace("2026-05-01", "2027-02-01")
                        .replace("2026-05-31", "2027-02-28"));
        List<String> lines = lineIds(company, id);

        autoMatch(company, id, company.asAccountant())
                .andExpect(jsonPath("$.matched").value(0))
                .andExpect(jsonPath("$.remaining[0].reason").value("AMOUNT_DIFFERS"))
                .andExpect(jsonPath("$.remaining[1].reason").value("AMOUNT_DIFFERS"));
        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lines.get(3) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$.length()").value(0));

        match(company, id, lines.get(0), salary).andExpect(status().isOk());
        match(company, id, lines.get(1), salary)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("vượt phần còn lại")));
        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lines.get(2) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$[0].docId").value(salary));
        match(company, id, lines.get(2), salary).andExpect(status().isOk());
        match(company, id, lines.get(3), salary)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.detail", containsString("đã khớp")));

        mvc.perform(postJson(STATEMENTS + "/" + id + "/lines/" + lines.get(0) + "/reset", "{}")
                        .header("If-Match", lineEtag(company, id, lines.get(0)))
                        .with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchMethod").doesNotExist());
        match(company, id, lines.get(1), salary).andExpect(status().isOk());
    }

    @Test
    void theReceiptKeepsItsBankReference() throws Exception {
        Company company = company();
        String id = approvedReceipt(company, receiptBody(company, company.bank(), "4000", "2027-02-01", " FT9 "));
        mvc.perform(get(RECEIPTS + "/" + id).with(company.asReceiptMaker()))
                .andExpect(jsonPath("$.bankRef").value("FT9"));
    }

    // ---- hỗ trợ ----

    private static String sample() throws Exception {
        return Files.readString(Path.of("..", "docs", "phases", "gd5", "data", "sao-ke-mau.csv"));
    }

    private static String fromFile(Company company, String no, String from, String to) {
        return "/from-file?cashAccountId=" + company.bank() + "&statementNo=" + no + "&periodFrom=" + from
                + "&periodTo=" + to;
    }

    private ResultActions upload(String path, String csv, RequestPostProcessor user) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(STATEMENTS + path)
                .contentType(MediaType.parseMediaType("text/csv"))
                .header(ApiRequests.IDEMPOTENCY_KEY, ApiRequests.newIdempotencyKey())
                .content(csv.getBytes(StandardCharsets.UTF_8))
                .with(user));
    }

    private ResultActions autoMatch(Company company, String statementId, RequestPostProcessor user) throws Exception {
        return mvc.perform(
                postJson(STATEMENTS + "/" + statementId + "/auto-match", "{}").with(user));
    }

    private ResultActions declare(Company company, String body, String ifMatch) throws Exception {
        return mvc.perform(layout(CASH + "/" + company.bank() + "/statement-layout", body, ifMatch)
                .with(company.as(CASH_MANAGER)));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder layout(
            String path, String body, String ifMatch) {
        return put(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("If-Match", ifMatch)
                .content(body);
    }

    private void expectMatched(Company company, String statementId, String lineId, String docId, String method)
            throws Exception {
        mvc.perform(get(STATEMENTS + "/" + statementId + "/lines/" + lineId).with(company.asAccountant()))
                .andExpect(jsonPath("$.matchedDocId").value(docId))
                .andExpect(jsonPath("$.matchMethod").value(method));
    }

    /** Phiếu chi lương thật cần cả bảng lương; ở đây chỉ cần loại phiếu, nên đổi loại của một phiếu đã duyệt ngay trong database. */
    private String salaryPayment(Company company, String amount, String date) throws Exception {
        String id = approvedPayment(company, company.bank(), amount, date);
        int changed = MepPostgres.jdbcAsSuperuser()
                .update(
                        "update fin.payment set kind = 'SALARY', payable_id = gen_random_uuid(), supplier_id = null,"
                                + " supplier_bank_account_id = null, payee_bank_name = null, payee_account_no = null,"
                                + " payee_account_holder = null, payee_changed_at = null where id = ?::uuid",
                        id);
        assertThat(changed).isEqualTo(1);
        return id;
    }

    private String docNo(Company company, String paymentId) throws Exception {
        return json.readTree(mvc.perform(get(PAYMENTS + "/" + paymentId).with(company.asPaymentMaker()))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("docNo")
                .asString();
    }

    private static long statementCount(Company company) {
        return AsTenantUser.count(MepPostgres.APP, company.tenant(), "select count(*) from fin.bank_statement");
    }
}
