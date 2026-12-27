package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phiếu chi nộp thuế (ADR 0071) trên PostgreSQL thật. Tình huống 33 so từng số với {@code docs/phases/bo-sung/data/README.md}: đỏ thì xem lại phép
 * tính của chương trình, không sửa số.
 */
class TaxPaymentIT extends BankStatementTestSupport {

    private static final String DUES = PAYMENTS + "/tax-dues?period=";

    @Autowired
    GeneralLedger ledger;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    // ---- Tình huống tính tay

    @Test
    void taxArisingAfterThePeriodDoesNotMixIntoWhatIsDueForIt() throws Exception {
        Company company = books();
        book(company, "2026-06-30", "112", "33311", "20000000");
        book(company, "2026-07-10", "112", "33311", "8000000");
        assertDue(company, "2026-06", "33311", "20000000");
        assertDue(company, "2026-Q2", "33311", "20000000");
        assertDue(company, "2026", "33311", "28000000");
        assertThat(balance(company, "33311")).isEqualTo("-28000000");

        String paid = draft(company, "2026-07-20", "20000000", tax("VAT", "2026-06", "20000000"));
        mvc.perform(get(PAYMENTS + "/" + paid).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.kind").value("TAX"))
                .andExpect(jsonPath("$.taxLines[0].accountCode").value("33311"))
                .andExpect(jsonPath("$.unallocatedAmount").value("0"))
                .andExpect(jsonPath("$.warnings.length()").value(0));
        post(company, paid);
        assertNothingDue(company, "2026-06");
        assertThat(balance(company, "33311")).isEqualTo("-8000000");

        String extra = draft(company, "2026-07-20", "5000000", tax("VAT", "2026-06", "5000000"));
        String uri = PAYMENTS + "/" + extra;
        mvc.perform(get(uri).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0]").value(containsString("nộp thừa 5000000 đồng")));
        mvc.perform(delete(uri)
                        .header("If-Match", etagOf(uri, company.asPaymentMaker()))
                        .with(company.asPaymentMaker()))
                .andExpect(status().isNoContent());

        post(company, reversalOf(company, paid));
        assertDue(company, "2026-06", "33311", "20000000");
        assertThat(balance(company, "33311")).isEqualTo("-28000000");
    }

    @Test
    void inputVatNotYetDeductedIsPointedOut() throws Exception {
        Company company = books();
        book(company, "2026-06-15", "112", "33311", "50000000");
        book(company, "2026-06-16", "1331", "112", "30000000");

        assertDue(company, "2026-06", "33311", "50000000")
                .andExpect(jsonPath("$.asOf").value("2026-06-30"))
                .andExpect(jsonPath("$.undeductedVat").value("30000000"));
        String payment = draft(company, "2026-07-20", "50000000", tax("VAT", "2026-06", "50000000"));
        mvc.perform(get(PAYMENTS + "/" + payment).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0]").value(containsString("30000000 đồng thuế GTGT đầu vào")));
    }

    @Test
    void eachLineDebitsItsOwnTaxAccountAndTheCashFlowStatementNetsAReversalInTheSameItem() throws Exception {
        Company company = books();
        book(company, "2026-06-30", "112", "33311", "20000000");
        book(company, "2026-07-20", "811", "3339", "1000000");
        book(company, "2026-07-05", "112", "3334", "3000000");
        String payment = draft(
                company, "2026-07-20", "21000000", tax("VAT", "2026-06", "20000000"), tax("FEE", "2026-07", "1000000"));
        String income = draft(company, "2026-07-20", "3000000", tax("CORPORATE_INCOME", "2026-Q2", "3000000"));
        BigDecimal salesCash = cashFlow(company, "01");

        post(company, payment);
        post(company, income);
        assertThat(entryLines(company, payment))
                .containsExactly("33311|20000000|0", "3339|1000000|0", "112|0|21000000");
        assertThat(cashFlow(company, "07")).isEqualByComparingTo("-21000000");
        assertThat(cashFlow(company, "05")).isEqualByComparingTo("-3000000");
        assertThat(cashFlow(company, "01")).isEqualByComparingTo(salesCash);

        BigDecimal otherReceipts = cashFlow(company, "06");
        String reversal = reversalOf(company, payment);
        mvc.perform(get(PAYMENTS + "/" + reversal).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.taxLines.length()").value(2));
        post(company, reversal);
        post(company, reversalOf(company, income));
        assertThat(entryLines(company, reversal))
                .containsExactlyInAnyOrder("33311|0|20000000", "3339|0|1000000", "112|21000000|0");
        assertThat(cashFlow(company, "07")).isEqualByComparingTo("0");
        assertThat(cashFlow(company, "05")).isEqualByComparingTo("0");
        assertThat(cashFlow(company, "06")).isEqualByComparingTo(otherReceipts);
    }

    // ---- Số còn phải nộp

    @Test
    void aPaymentWaitingForApprovalOrPostingCountsAgainstWhatIsLeft() throws Exception {
        Company company = books();
        book(company, "2026-06-30", "112", "33311", "20000000");
        String first = draft(company, "2026-07-20", "15000000", tax("VAT", "2026-06", "15000000"));
        String second = draft(company, "2026-07-20", "15000000", tax("VAT", "2026-06", "15000000"));
        assertWarning(company, second, null);

        submit(company, first).andExpect(status().isOk());
        assertHeld(company, "15000000", "5000000");
        assertWarning(company, second, "nộp thừa 10000000 đồng");
        assertWarning(company, first, null);
        approve(company, first);
        assertHeld(company, "15000000", "5000000");
        processor.processBatch();
        assertHeld(company, "0", "5000000");
        assertWarning(company, second, "nộp thừa 10000000 đồng");
        // Chỉ cảnh báo: vẫn trình và duyệt được.
        post(company, second);
        assertNothingDue(company, "2026-06");
    }

    @Test
    void linesOfTwoPeriodsOnOneAccountAreCheckedTogether() throws Exception {
        Company company = books();
        book(company, "2026-05-31", "112", "33311", "10000000");
        book(company, "2026-06-30", "112", "33311", "20000000");
        String payment = draft(
                company,
                "2026-07-20",
                "30000000",
                tax("VAT", "2026-05", "10000000"),
                tax("VAT", "2026-06", "20000000"));
        assertWarning(company, payment, null);
        String uri = PAYMENTS + "/" + payment;
        mvc.perform(put(uri).header("If-Match", etagOf(uri, company.asPaymentMaker()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(
                                company,
                                "2026-07-20",
                                "31000000",
                                tax("VAT", "2026-05", "10000000"),
                                tax("VAT", "2026-06", "21000000")))
                        .with(company.asPaymentMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0]").value(containsString("Dòng 2: nộp thừa 1000000 đồng")));
        mvc.perform(put(uri).header("If-Match", etagOf(uri, company.asPaymentMaker()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(company, "2026-07-20", "9000000", tax("LAND", "2026", "9000000")))
                        .with(company.asPaymentMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taxLines.length()").value(1))
                .andExpect(jsonPath("$.taxLines[0].accountCode").value("3337"));
    }

    // ---- Dạng của phiếu

    @Test
    void everyMistakeOfTheFormIsNamedAtItsLine() throws Exception {
        Company company = books();
        create(
                        company,
                        body(
                                        company,
                                        "2026-07-20",
                                        "10000000",
                                        tax("VAT", "2026-13", "1000000"),
                                        "{\"taxType\":\"LAND\",\"accountCode\":\"3338\",\"period\":\"2026\",\"amount\":\"1000000\"}",
                                        tax("FEE", "2026", "1000000"),
                                        tax("FEE", "2026", "0"))
                                .replace(
                                        "\"payeeName\"", "\"supplierId\":\"" + company.supplier() + "\",\"payeeName\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[*].field")
                        .value(org.hamcrest.Matchers.containsInAnyOrder(
                                "supplierId",
                                "taxLines[0].period",
                                "taxLines[1].accountCode",
                                "taxLines[3].period",
                                "taxLines[3].amount",
                                "amount")));
        create(company, body(company, "2026-07-20", "1000000")).andExpect(status().isBadRequest());
        create(
                        company,
                        body(company, "2026-07-20", "1000000", tax("VAT", "2026-06", "1000000"))
                                .replace("\"TAX\"", "\"INCOME_TAX\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("taxLines"));
        create(
                        company,
                        body(
                                company,
                                "2026-07-20",
                                "1000000",
                                "{\"taxType\":\"VAT\",\"accountCode\":\"333111\",\"period\":\"2026-06\",\"amount\":\"1000000\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taxLines[0].accountCode").value("333111"));
        mvc.perform(get(DUES + "2026-6").with(company.asPaymentMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"));
    }

    // ---- Lệnh chuyển tiền, sao kê, quyền

    @Test
    void aTaxPaymentStaysOutOfTransferOrdersButMatchesTheStatement() throws Exception {
        Company company = books();
        String payment = draft(company, "2026-07-20", "4000000", tax("CUSTOMS", "2026-07", "4000000"));
        post(company, payment);
        RequestPostProcessor treasury =
                company.as("finance.transfer-order:read", "finance.transfer-order:create", "finance.payment:read");
        mvc.perform(get("/api/transfer-orders/candidates?cashAccountId=" + company.bank())
                        .with(treasury))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(postJson(
                                "/api/transfer-orders",
                                "{\"cashAccountId\":\"" + company.bank()
                                        + "\",\"orderDate\":\"2026-07-20\",\"paymentIds\":[\"" + payment + "\"]}")
                        .with(treasury))
                .andExpect(status().is4xxClientError());

        String statement = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-1",
                        "4000000",
                        "0",
                        line("2026-05-12", "OUT", "4000000", "Nop thue nhap khau", "R1")));
        match(company, statement, lineIds(company, statement).get(0), payment).andExpect(status().isOk());
    }

    @Test
    void duesNeedTheMakerPermissionAndStayInsideTheTenant() throws Exception {
        Company company = books();
        book(company, "2026-06-30", "112", "33311", "20000000");
        String payment = draft(company, "2026-07-20", "20000000", tax("VAT", "2026-06", "20000000"));
        submit(company, payment).andExpect(status().isOk());

        mvc.perform(get(DUES + "2026-06").with(company.asPaymentApprover())).andExpect(status().isForbidden());
        RequestPostProcessor stranger =
                authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), PAYMENT_MAKER));
        mvc.perform(get(PAYMENTS + "/" + payment).with(stranger)).andExpect(status().isNotFound());
        Company other = books();
        assertNothingDue(other, "2026-06");
        assertThat(inTenant(
                        other,
                        () -> jdbc.sql("select count(*) from fin.payment_tax_line")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    // ---- Dữ liệu

    private Company books() throws Exception {
        Company company = company();
        clock.setInstant(Instant.parse("2026-07-20T03:00:00Z"));
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}").with(company.as("accounting.period:create")))
                .andExpect(status().isCreated());
        inTenant(company, () -> {
            initializers.forEach(TenantInitializer::initializeCurrentTenant);
            return Boolean.TRUE;
        });
        return company;
    }

    private static String tax(String type, String period, String amount) {
        return "{\"taxType\":\"" + type + "\",\"period\":\"" + period + "\",\"amount\":\"" + amount + "\"}";
    }

    private static String body(Company company, String date, String amount, String... taxLines) {
        return "{\"kind\":\"TAX\",\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date
                + "\",\"cashAccountId\":\"" + company.bank()
                + "\",\"payeeName\":\"Kho bạc Nhà nước\",\"amount\":\"" + amount
                + "\",\"description\":\"Nộp thuế\",\"lines\":[],\"taxLines\":[" + String.join(",", taxLines) + "]}";
    }

    private ResultActions create(Company company, String body) throws Exception {
        return mvc.perform(postJson(PAYMENTS, body).with(company.asPaymentMaker()));
    }

    private String draft(Company company, String date, String amount, String... taxLines) throws Exception {
        return idOf(create(company, body(company, date, amount, taxLines))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private ResultActions submit(Company company, String payment) throws Exception {
        return mvc.perform(postJson(PAYMENTS + "/" + payment + "/submit", "{}").with(company.asPaymentMaker()));
    }

    private void approve(Company company, String payment) throws Exception {
        String uri = PAYMENTS + "/" + payment;
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etagOf(uri, company.asPaymentApprover()))
                        .with(company.asPaymentApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    private void post(Company company, String payment) throws Exception {
        submit(company, payment).andExpect(status().isOk());
        approve(company, payment);
        processor.processBatch();
        mvc.perform(get(PAYMENTS + "/" + payment).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private String reversalOf(Company company, String payment) throws Exception {
        return idOf(mvc.perform(postJson(
                                PAYMENTS + "/" + payment + "/reverse",
                                "{\"docDate\":\"2026-07-20\",\"reason\":\"Kho bạc trả lại tiền\"}")
                        .with(company.asPaymentMaker()))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private void book(Company company, String date, String debit, String credit, String amount) {
        BigDecimal value = new BigDecimal(amount);
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse(date),
                        LedgerSource.MANUAL,
                        "TEST_ENTRY",
                        UUID.randomUUID(),
                        null,
                        null,
                        null,
                        "Số thuế mẫu",
                        List.of(
                                new LedgerLine(debit, value, BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine(credit, BigDecimal.ZERO, value, null, null, null, null)))));
    }

    // ---- So số

    private ResultActions assertDue(Company company, String period, String account, String amount) throws Exception {
        return mvc.perform(get(DUES + period).with(company.asPaymentMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dues.length()").value(1))
                .andExpect(jsonPath("$.dues[0].taxType").value("VAT"))
                .andExpect(jsonPath("$.dues[0].accountCode").value(account))
                .andExpect(jsonPath("$.dues[0].dueAmount").value(amount));
    }

    private void assertNothingDue(Company company, String period) throws Exception {
        JsonNode dues = json.readTree(mvc.perform(get(DUES + period).with(company.asPaymentMaker()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("dues");
        dues.forEach(due -> assertThat(due.get("dueAmount").asString()).isEqualTo("0"));
    }

    private void assertHeld(Company company, String held, String available) throws Exception {
        mvc.perform(get(DUES + "2026-06").with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.dues[0].heldAmount").value(held))
                .andExpect(jsonPath("$.dues[0].availableAmount").value(available));
    }

    private void assertWarning(Company company, String payment, String expected) throws Exception {
        ResultActions found = mvc.perform(get(PAYMENTS + "/" + payment).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.warnings.length()").value(expected == null ? 0 : 1));
        if (expected != null) {
            found.andExpect(jsonPath("$.warnings[0]").value(containsString(expected)));
        }
    }

    /** Chỉ tiêu của B03 tháng 7/2026. */
    private BigDecimal cashFlow(Company company, String code) throws Exception {
        JsonNode lines = json.readTree(mvc.perform(get("/api/financial-statements/B03?from=2026-07-01&to=2026-07-31")
                                .with(company.as("accounting.financial-statement:read")))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("lines");
        for (JsonNode line : lines) {
            if (line.get("code").asString().equals(code)) {
                return new BigDecimal(line.get("current").asString());
            }
        }
        throw new AssertionError("B03 không có chỉ tiêu " + code);
    }

    private String balance(Company company, String account) {
        return inTenant(
                company,
                () -> jdbc.sql("select coalesce(sum(debit - credit), 0) from acc.journal_line where account_code = :a")
                        .param("a", account)
                        .query(BigDecimal.class)
                        .single()
                        .toPlainString());
    }

    private List<String> entryLines(Company company, String document) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                        select l.account_code || '|' || l.debit || '|' || l.credit
                        from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where e.source_doc_id = :id order by l.line_no
                        """)
                        .param("id", UUID.fromString(document))
                        .query(String.class)
                        .list());
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
