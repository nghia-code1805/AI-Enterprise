package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phiếu chi trả tiền khách hàng (ADR 0069) trên PostgreSQL thật. Tình huống 15 so từng số với
 * {@code docs/phases/bo-sung/data/README.md}: đỏ thì xem lại phép tính của chương trình, không sửa số.
 */
class CustomerRefundIT extends BankStatementTestSupport {

    private static final String INVOICE = "SALES_INVOICE";
    private static final String RETURN = "SALES_RETURN";
    private static final String EXCEEDS = "MEP-FIN-REFUND-EXCEEDS-CREDIT";
    private static final String ORDERS = "/api/transfer-orders";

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
    void aRefundTakesFromTwoCreditsAndItsReversalGivesThemBack() throws Exception {
        Company company = books();
        String account = customerAccount(company, LONG_AGO);
        UUID h1 = UUID.randomUUID();
        UUID tl1 = UUID.randomUUID();
        postEntry(company, INVOICE, h1, "110000000", "2026-01-10");
        assertBooks(company, h1, "110000000", null, "0", null, "0", "110000000", "0");
        String t1 = receipt(company, "2026-01-12", "120000000", h1, "110000000");
        assertBooks(company, h1, "0", t1, "10000000", null, "0", "-10000000", "120000000");
        postEntry(company, RETURN, tl1, "-22000000", "2026-01-14");
        assertBooks(company, h1, "0", t1, "10000000", tl1, "22000000", "-32000000", "120000000");

        String c1 = draft(
                company,
                account,
                "2026-01-15",
                "25000000",
                line("RECEIPT", t1, "10000000"),
                line(RETURN, tl1, "15000000"));
        submit(company, c1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warnings.length()").value(0));
        approve(company, c1);
        mvc.perform(get(PAYMENTS + "/customer-credits?customerId=" + company.customer())
                        .with(company.asPaymentMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].settleDocType").value("RECEIPT"))
                .andExpect(jsonPath("$[0].docNo").value("PT-2026-000001"))
                .andExpect(jsonPath("$[0].heldAmount").value("10000000"))
                .andExpect(jsonPath("$[0].availableAmount").value("0"))
                .andExpect(jsonPath("$[1].settleDocId").value(tl1.toString()))
                .andExpect(jsonPath("$[1].openAmount").value("22000000"))
                .andExpect(jsonPath("$[1].heldAmount").value("15000000"))
                .andExpect(jsonPath("$[1].availableAmount").value("7000000"));
        processor.processBatch();
        assertBooks(company, h1, "0", t1, "0", tl1, "7000000", "-7000000", "95000000");
        assertThat(entryLines(company, c1)).containsExactly("131|10000000|0", "131|15000000|0", "112|0|25000000");
        mvc.perform(get(PAYMENTS + "/" + c1).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.kind").value("CUSTOMER_REFUND"))
                .andExpect(jsonPath("$.customerId").value(company.customer().toString()))
                .andExpect(jsonPath("$.unallocatedAmount").value("0"))
                .andExpect(jsonPath("$.payeeAccountNoMasked").value("****7654"));

        String tooMuch = draft(company, account, "2026-01-16", "8000000", line(RETURN, tl1, "8000000"));
        submit(company, tooMuch)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EXCEEDS))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].amount"))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("7000000")));
        String rest = draft(company, account, "2026-01-16", "7000000", line(RETURN, tl1, "7000000"));
        submit(company, rest).andExpect(status().isOk());
        String second = draft(company, account, "2026-01-16", "1000000", line(RETURN, tl1, "1000000"));
        submit(company, second)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EXCEEDS));

        String reversal = idOf(reverse(PAYMENTS, c1, company.asPaymentMaker())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("CUSTOMER_REFUND"))
                .andReturn());
        submit(company, reversal).andExpect(status().isOk());
        approve(company, reversal);
        processor.processBatch();
        assertBooks(company, h1, "0", t1, "10000000", tl1, "22000000", "-32000000", "120000000");
    }

    // ---- Tiền chỉ đi ra một lần

    @Test
    void twoRefundsOfTheSameCreditSubmittedTogetherLetOnlyOneThrough() throws Exception {
        Company company = books();
        String account = customerAccount(company, LONG_AGO);
        String t1 = receipt(company, "2026-01-12", "10000000", null, null);
        List<String> payments = List.of(
                draft(company, account, "2026-01-15", "6000000", line("RECEIPT", t1, "6000000")),
                draft(company, account, "2026-01-15", "6000000", line("RECEIPT", t1, "6000000")));
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> submit(company, payments.get(next.getAndIncrement()))
                        .andReturn()
                        .getResponse()
                        .getStatus());

        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .containsExactlyInAnyOrder(200, 409);
    }

    @Test
    void aReceiptIsEitherReversedOrRefundedNeverBoth() throws Exception {
        Company company = books();
        String account = customerAccount(company, LONG_AGO);
        String refunded = receipt(company, "2026-01-12", "10000000", null, null);
        String payment = draft(company, account, "2026-01-15", "4000000", line("RECEIPT", refunded, "4000000"));
        submit(company, payment).andExpect(status().isOk());

        reverse(RECEIPTS, refunded, company.asReceiptMaker())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-NOT-REVERSIBLE"))
                .andExpect(jsonPath("$.detail").value(containsString("trả lại khách hàng")));
        approve(company, payment);
        processor.processBatch();
        reverse(RECEIPTS, refunded, company.asReceiptMaker())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("PC-2026-000001")));
        String undone = idOf(reverse(PAYMENTS, payment, company.asPaymentMaker())
                .andExpect(status().isCreated())
                .andReturn());
        submit(company, undone).andExpect(status().isOk());
        approve(company, undone);
        processor.processBatch();
        reverse(RECEIPTS, refunded, company.asReceiptMaker()).andExpect(status().isCreated());

        // Phiếu thu đã có phiếu đảo, dù còn nháp, thì không trả từ nó nữa.
        String late = draft(company, account, "2026-01-15", "1000000", line("RECEIPT", refunded, "1000000"));
        submit(company, late)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EXCEEDS));
    }

    // ---- Tài khoản nhận

    @Test
    void anAccountChangedWithinSevenDaysNeedsOneMoreApproverAndALaterChangeStopsApproval() throws Exception {
        Company company = books();
        String t1 = receipt(company, "2026-01-12", "10000000", null, null);
        String fresh = customerAccount(company, NOW.minus(Duration.ofDays(3)));
        String payment = draft(company, fresh, "2026-01-15", "4000000", line("RECEIPT", t1, "4000000"));
        submit(company, payment).andExpect(status().isOk());
        String uri = PAYMENTS + "/" + payment;
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etagOf(uri, company.asPaymentApprover()))
                        .with(company.asPaymentApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));

        String accounts = "/api/customers/" + company.customer() + "/bank-accounts";
        RequestPostProcessor keeper = keeper(company);
        mvc.perform(put(accounts + "/" + fresh)
                        .header("If-Match", etagOf(accounts + "/" + fresh, keeper))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountBody("0099887000000", "ACTIVE"))
                        .with(keeper))
                .andExpect(status().isOk());
        RequestPostProcessor second =
                authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), PAYMENT_APPROVER));
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etagOf(uri, second))
                        .with(second))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-PAYEE-CHANGED"));
    }

    @Test
    void onlyChangingTheDetailsOfAnAccountMovesItsChangeTime() throws Exception {
        Company company = company();
        String account = customerAccount(company, LONG_AGO);
        String uri = "/api/customers/" + company.customer() + "/bank-accounts/" + account;
        RequestPostProcessor keeper = keeper(company);
        // Tài khoản có từ trước khi có cột này: lấy lần sửa gần nhất, và ngừng dùng không làm nó thành mới đổi.
        inTenant(
                company,
                () -> jdbc.sql("update md.customer_bank_account set details_changed_at = null")
                        .update());
        for (String status : List.of("INACTIVE", "ACTIVE")) {
            mvc.perform(put(uri).header("If-Match", etagOf(uri, keeper))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(accountBody("0099887007654", status))
                            .with(keeper))
                    .andExpect(status().isOk());
        }
        mvc.perform(get(uri).with(keeper))
                .andExpect(jsonPath("$.detailsChangedAt").value(LONG_AGO.toString()));
    }

    // ---- Điều kiện của phiếu

    @Test
    void theLinesMustNameEveryCreditAndTheCustomerMayBeInactiveOrOwingElsewhere() throws Exception {
        Company company = books();
        String account = customerAccount(company, LONG_AGO);
        String t1 = receipt(company, "2026-01-12", "10000000", null, null);
        postEntry(company, INVOICE, UUID.randomUUID(), "3000000", "2026-01-13");

        create(company, body(company, account, "2026-01-15", "5000000", line("RECEIPT", t1, "4000000")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-PAYMENT-INVALID"));
        create(company, body(company, account, "2026-01-15", "5000000", line("SUPPLIER_INVOICE", t1, "5000000")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].settleDocType"));
        create(
                        company,
                        body(company, account, "2026-01-15", "5000000", line("RECEIPT", t1, "5000000"))
                                .replace("\"customerId\"", "\"supplierId\""))
                .andExpect(status().isBadRequest());
        create(
                        company,
                        body(
                                company,
                                company.supplierAccount().toString(),
                                "2026-01-15",
                                "5000000",
                                line("RECEIPT", t1, "5000000")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("customerBankAccountId"));

        RequestPostProcessor partnerKeeper = company.as("masterdata.customer:read", "masterdata.customer:update");
        String customer = "/api/customers/" + company.customer();
        mvc.perform(postJson(customer + "/deactivate", "{}")
                        .header("If-Match", etagOf(customer, partnerKeeper))
                        .with(partnerKeeper))
                .andExpect(status().isOk());
        String payment = draft(company, account, "2026-01-15", "5000000", line("RECEIPT", t1, "5000000"));
        submit(company, payment)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warnings[0]").value(containsString("3000000")));
        approve(company, payment);
        processor.processBatch();
        assertThat(open(company, "RECEIPT", UUID.fromString(t1))).isEqualTo("5000000");

        RequestPostProcessor stranger =
                authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), PAYMENT_MAKER));
        mvc.perform(get(PAYMENTS + "/" + payment).with(stranger)).andExpect(status().isNotFound());
        mvc.perform(get(PAYMENTS + "/customer-credits?customerId=" + company.customer())
                        .with(stranger))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(PAYMENTS + "/customer-credits?customerId=" + company.customer())
                        .with(company.asPaymentApprover()))
                .andExpect(status().isForbidden());
    }

    // ---- Lệnh chuyển tiền và sao kê

    @Test
    void aRefundGoesIntoATransferOrderWithTheCustomerAccountAndMatchesTheStatement() throws Exception {
        Company company = books();
        String account = customerAccount(company, LONG_AGO);
        String t1 = receipt(company, "2026-01-12", "10000000", null, null);
        String payment = draft(company, account, "2026-01-15", "4000000", line("RECEIPT", t1, "4000000"));
        submit(company, payment).andExpect(status().isOk());
        approve(company, payment);
        processor.processBatch();
        String[] base = {
            "finance.transfer-order:read",
            "finance.transfer-order:create",
            "finance.transfer-order:export",
            "finance.payment:read"
        };
        RequestPostProcessor treasury = company.as(base);
        mvc.perform(get(ORDERS + "/candidates?cashAccountId=" + company.bank()).with(treasury))
                .andExpect(jsonPath("$[0].paymentId").value(payment));
        String order = idOf(mvc.perform(postJson(
                                ORDERS,
                                "{\"cashAccountId\":\"" + company.bank()
                                        + "\",\"orderDate\":\"2026-06-01\",\"paymentIds\":[\"" + payment + "\"]}")
                        .with(treasury))
                .andExpect(status().isCreated())
                .andReturn());
        String exports = ORDERS + "/" + order + "/exports";
        mvc.perform(postJson(exports, "{}")
                        .header("If-Match", etagOf(ORDERS + "/" + order, treasury))
                        .with(treasury))
                .andExpect(status().isForbidden());
        RequestPostProcessor exporter =
                company.as(base[0], base[1], base[2], base[3], "masterdata.customer-bank-account:read");
        mvc.perform(postJson(exports, "{}")
                        .header("If-Match", etagOf(ORDERS + "/" + order, exporter))
                        .with(exporter))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.changedAccounts.length()").value(0));

        String statement = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-1",
                        "4000000",
                        "0",
                        line("2026-05-12", "OUT", "4000000", "Tra lai tien KH", "R1")));
        match(company, statement, lineIds(company, statement).get(0), payment).andExpect(status().isOk());
    }

    // ---- Dữ liệu

    private Company books() throws Exception {
        Company company = company();
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}").with(company.as("accounting.period:create")))
                .andExpect(status().isCreated());
        inTenant(company, () -> {
            initializers.forEach(TenantInitializer::initializeCurrentTenant);
            return Boolean.TRUE;
        });
        return company;
    }

    private RequestPostProcessor keeper(Company company) {
        return company.as("masterdata.customer-bank-account:read", "masterdata.customer-bank-account:update");
    }

    private String customerAccount(Company company, Instant at) throws Exception {
        clock.setInstant(at);
        try {
            return idOf(mvc.perform(postJson(
                                    "/api/customers/" + company.customer() + "/bank-accounts",
                                    accountBody("0099887007654"))
                            .with(keeper(company)))
                    .andExpect(status().isCreated())
                    .andReturn());
        } finally {
            clock.setInstant(NOW);
        }
    }

    private static String accountBody(String number, String status) {
        return accountBody(number).replace("}", ",\"status\":\"" + status + "\"}");
    }

    private static String accountBody(String number) {
        return "{\"bankName\":\"Techcombank\",\"accountNo\":\"" + number + "\",\"accountHolder\":\"CONG TY K\"}";
    }

    /** Phiếu thu qua ngân hàng đã ghi sổ; {@code invoice} trống là toàn bộ tiền ứng trước. */
    private String receipt(Company company, String date, String amount, UUID invoice, String settled) throws Exception {
        String lines = invoice == null ? "" : line(INVOICE, invoice, settled);
        String id = approvedReceipt(
                company,
                receiptBody(company, company.bank(), amount, date, "")
                        .replace("\"lines\":[]", "\"lines\":[" + lines + "]"));
        processor.processBatch();
        return id;
    }

    private static String line(String type, Object document, String amount) {
        return "{\"settleDocType\":\"" + type + "\",\"settleDocId\":\"" + document + "\",\"amount\":\"" + amount
                + "\"}";
    }

    private static String body(Company company, String account, String date, String amount, String... lines) {
        return "{\"kind\":\"CUSTOMER_REFUND\",\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date
                + "\",\"cashAccountId\":\"" + company.bank() + "\",\"customerId\":\"" + company.customer()
                + "\",\"payeeName\":\"Công ty K\",\"customerBankAccountId\":\"" + account + "\",\"amount\":\"" + amount
                + "\",\"description\":\"Trả lại tiền thừa\",\"lines\":[" + String.join(",", lines) + "]}";
    }

    private ResultActions create(Company company, String body) throws Exception {
        return mvc.perform(postJson(PAYMENTS, body).with(company.asPaymentMaker()));
    }

    private String draft(Company company, String account, String date, String amount, String... lines)
            throws Exception {
        return idOf(create(company, body(company, account, date, amount, lines))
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

    private ResultActions reverse(String path, String original, RequestPostProcessor user) throws Exception {
        return mvc.perform(postJson(
                        path + "/" + original + "/reverse",
                        "{\"docDate\":\"2026-01-20\",\"reason\":\"Ngân hàng trả lại tiền\"}")
                .with(user));
    }

    /** Dương: Nợ 131 / Có 511. Âm: Nợ 521 / Có 131. */
    private void postEntry(Company company, String type, UUID document, String amount, String date) {
        BigDecimal value = new BigDecimal(amount);
        BigDecimal debit = value.max(BigDecimal.ZERO);
        BigDecimal credit = value.negate().max(BigDecimal.ZERO);
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse(date),
                        LedgerSource.MANUAL,
                        type,
                        document,
                        null,
                        null,
                        null,
                        "Công nợ mẫu",
                        List.of(
                                new LedgerLine(
                                        "131", debit, credit, null, PartnerType.CUSTOMER, company.customer(), null),
                                new LedgerLine("511", credit, debit, null, null, null, null)))));
    }

    // ---- So số

    private void assertBooks(
            Company company,
            UUID invoice,
            String invoiceOpen,
            String receipt,
            String receiptOpen,
            UUID returned,
            String returnedOpen,
            String receivable,
            String bank) {
        assertThat(open(company, INVOICE, invoice)).as("H1 còn mở").isEqualTo(invoiceOpen);
        if (receipt != null) {
            assertThat(open(company, "RECEIPT", UUID.fromString(receipt)))
                    .as("T1 còn dư")
                    .isEqualTo(receiptOpen);
        }
        if (returned != null) {
            assertThat(open(company, RETURN, returned)).as("TL1 còn dư").isEqualTo(returnedOpen);
        }
        assertThat(balance(company, "131")).as("số dư 131").isEqualTo(receivable);
        assertThat(balance(company, "112")).as("số dư ngân hàng").isEqualTo(bank);
    }

    private String open(Company company, String docType, UUID document) {
        return number(
                company,
                "select sum(open_amount) from acc.open_item where source_doc_type = '" + docType
                        + "' and source_doc_id = '" + document + "'");
    }

    private String balance(Company company, String account) {
        return number(
                company,
                "select coalesce(sum(debit - credit), 0) from acc.journal_line where system_code like '" + account
                        + "%'");
    }

    private String number(Company company, String sql) {
        return inTenant(
                company, () -> jdbc.sql(sql).query(BigDecimal.class).single().toPlainString());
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
