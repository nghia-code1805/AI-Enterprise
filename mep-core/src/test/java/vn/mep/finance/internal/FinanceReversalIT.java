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
import java.time.Duration;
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
import org.springframework.test.web.servlet.MvcResult;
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
 * Đảo phiếu thu và phiếu chi nhà cung cấp (ADR 0067) trên PostgreSQL thật. Tình huống 1–3 so từng số với
 * {@code docs/phases/bo-sung/data/README.md}: đỏ thì xem lại phép tính của chương trình, không sửa số.
 */
class FinanceReversalIT extends BankStatementTestSupport {

    private static final String VOUCHER = "JOURNAL_VOUCHER";
    private static final String NOT_REVERSIBLE = "MEP-FIN-NOT-REVERSIBLE";
    private static final String ORDERS = "/api/transfer-orders";
    private static final String CLEARINGS = "/api/open-item-clearings";
    private static final String[] TREASURY = {
        "finance.transfer-order:read",
        "finance.transfer-order:create",
        "finance.transfer-order:export",
        "finance.payment:read",
        "masterdata.supplier-bank-account:read"
    };
    private static final String[] CLERK = {
        "accounting.open-item:read",
        "accounting.open-item:update",
        "accounting.open-item:cancel",
        "accounting.posting-event:read",
        "accounting.posting-event:post"
    };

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
    void reversingAReceiptReopensItsInvoiceAndRemovesThePrepayment() throws Exception {
        Company company = books();
        UUID h1 = UUID.randomUUID();
        postDebt(company, h1, "131", "110000000", "2026-01-10");
        assertReceivable(company, h1, "110000000", null, "0", "110000000", "0");

        String t1 = post(company, receipt(company, "2026-01-15", "80000000", allocation(h1, "60000000")));
        assertReceivable(company, h1, "50000000", t1, "20000000", "30000000", "80000000");

        // Quy tắc hiện hành không còn: bút toán đảo vẫn đúng ảnh bút toán gốc.
        inTenant(
                company,
                () -> jdbc.sql("update acc.posting_rule set status = 'INACTIVE' where event_code = 'FIN-RCV'")
                        .update());
        String reversal = idOf(reverse(RECEIPTS, t1, "2026-01-20", company.asReceiptMaker())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.reversalOfId").value(t1))
                .andExpect(jsonPath("$.amount").value("80000000"))
                .andExpect(jsonPath("$.unallocatedAmount").value("20000000"))
                .andExpect(jsonPath("$.lines[0].settleDocId").value(h1.toString()))
                .andExpect(jsonPath("$.description").value("Đảo phiếu thu PT-2026-000001: Thu nhầm khách hàng khác"))
                .andReturn());
        approve(company, RECEIPTS, reversal).andExpect(jsonPath("$.docNo").value("PT-2026-000002"));
        processor.processBatch();
        assertReceivable(company, h1, "110000000", t1, "0", "110000000", "0");
        assertThat(entryLines(company, reversal)).containsExactly("112|0|80000000", "131|60000000|0", "131|20000000|0");
        for (String id : List.of(t1, reversal)) {
            mvc.perform(get(RECEIPTS + "/" + id).with(company.asReceiptMaker()))
                    .andExpect(jsonPath("$.status").value("POSTED"));
        }
        mvc.perform(get(RECEIPTS + "/" + t1).with(company.asReceiptMaker()))
                .andExpect(jsonPath("$.reversedById").value(reversal));
        mvc.perform(get(RECEIPTS + "?from=2026-01-15&to=2026-01-15").with(company.asReceiptMaker()))
                .andExpect(jsonPath("$.items[0].reversedById").value(reversal));
        assertThat(inTenant(
                        company,
                        () -> jdbc.sql("select posting_rule_id is null from acc.posting_event where document_id = :id")
                                .param("id", UUID.fromString(reversal))
                                .query(Boolean.class)
                                .single()))
                .isTrue();

        inTenant(
                company,
                () -> jdbc.sql("update acc.posting_rule set status = 'ACTIVE' where event_code = 'FIN-RCV'")
                        .update());
        String t2 = post(company, receipt(company, "2026-01-21", "110000000", allocation(h1, "110000000")));
        assertReceivable(company, h1, "0", t2, "0", "0", "110000000");
    }

    @Test
    void reversingOneOfTwoReceiptsInTheSameClearingKeepsTheOtherOneSettled() throws Exception {
        Company company = books();
        UUID h2 = UUID.randomUUID();
        String a = post(company, receipt(company, "2026-01-11", "30000000", allocation(h2, "30000000")));
        String b = post(company, receipt(company, "2026-01-12", "50000000", allocation(h2, "50000000")));
        postDebt(company, h2, "131", "100000000", "2026-01-15");
        assertThat(open(company, VOUCHER, h2)).isEqualTo("20000000");
        assertThat(clearings(company)).containsExactly("REFERENCE ACTIVE 80000000");

        String reversal = idOf(reverse(RECEIPTS, a, "2026-01-20", company.asReceiptMaker())
                .andExpect(status().isCreated())
                .andReturn());
        approve(company, RECEIPTS, reversal);
        processor.processBatch();

        assertThat(open(company, VOUCHER, h2)).isEqualTo("50000000");
        assertThat(open(company, "RECEIPT", UUID.fromString(a))).isEqualTo("0");
        assertThat(open(company, "RECEIPT", UUID.fromString(b))).isEqualTo("0");
        assertThat(open(company, "RECEIPT", UUID.fromString(reversal))).isEqualTo("0");
        assertThat(balance(company, "131")).isEqualTo("50000000");
        assertThat(clearings(company))
                .containsExactlyInAnyOrder(
                        "REFERENCE CANCELLED 80000000", "REFERENCE ACTIVE 50000000", "REVERSAL ACTIVE 30000000");
    }

    @Test
    void aPaymentWhoseMoneyWasClearedByHandIsReversedOnlyAfterThatClearingIsCancelled() throws Exception {
        Company company = books();
        UUID m1 = UUID.randomUUID();
        UUID m2 = UUID.randomUUID();
        postDebt(company, m1, "331", "55000000", "2026-01-10");
        String c1 = post(company, payment(company, "2026-01-12", "70000000", allocation(m1, "55000000")));
        postDebt(company, m2, "331", "40000000", "2026-01-14");
        String manual = clearByHand(company, c1, m2, "15000000");
        assertPayable(company, m1, "0", m2, "25000000", c1, "0", "-25000000");

        reverse(PAYMENTS, c1, "2026-01-20", company.asPaymentMaker())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(NOT_REVERSIBLE))
                .andExpect(jsonPath("$.detail").value(containsString(manual)));
        cancelClearing(company, manual);
        assertPayable(company, m1, "0", m2, "40000000", c1, "15000000", "-25000000");

        String reversal = idOf(reverse(PAYMENTS, c1, "2026-01-20", company.asPaymentMaker())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.payeeAccountNoMasked").value("****4567"))
                .andReturn());
        approve(company, PAYMENTS, reversal).andExpect(jsonPath("$.docNo").value("PC-2026-000002"));
        processor.processBatch();
        assertPayable(company, m1, "55000000", m2, "40000000", c1, "0", "-95000000");
        assertThat(balance(company, "112")).isEqualTo("0");
    }

    // ---- Chen ngang

    @Test
    void aClearingMadeBetweenApprovalAndPostingSendsTheReversalToTheErrorQueue() throws Exception {
        Company company = books();
        UUID invoice = UUID.randomUUID();
        String receipt = post(company, receipt(company, "2026-01-11", "1000000"));
        postDebt(company, invoice, "131", "1000000", "2026-01-12");
        String reversal = idOf(reverse(RECEIPTS, receipt, "2026-01-20", company.asReceiptMaker())
                .andExpect(status().isCreated())
                .andReturn());
        approve(company, RECEIPTS, reversal);
        String manual = clearByHand(company, receipt, invoice, "400000");

        processor.processBatch();

        String event = inTenant(
                company,
                () -> jdbc.sql("select id::text from acc.posting_event where document_id = :id and status = 'ERROR'"
                                + " and error_code = 'MEP-ACC-REVERSAL-BLOCKED'")
                        .param("id", UUID.fromString(reversal))
                        .query(String.class)
                        .single());
        mvc.perform(get(RECEIPTS + "/" + reversal).with(company.asReceiptMaker()))
                .andExpect(jsonPath("$.status").value("APPROVED"));
        cancelClearing(company, manual);
        RequestPostProcessor clerk = company.as(CLERK);
        mvc.perform(postJson("/api/posting-events/" + event + "/retry", "{}")
                        .header("If-Match", etagOf("/api/posting-events/" + event, clerk))
                        .with(clerk))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        assertThat(open(company, VOUCHER, invoice)).isEqualTo("1000000");
        assertThat(balance(company, "131")).isEqualTo("1000000");
    }

    @Test
    void twoPeopleReversingTheSameReceiptGetOneReversal() throws Exception {
        Company company = books();
        String receipt = post(company, receipt(company, "2026-01-11", "1000000"));

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> reverse(RECEIPTS, receipt, "2026-01-20", company.asReceiptMaker())
                        .andReturn()
                        .getResponse());

        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsExactlyInAnyOrder(201, 409);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getContentAsString())
                .anyMatch(body -> body.contains("MEP-FIN-ALREADY-REVERSED"));
    }

    @Test
    void aPaymentIsEitherReversedOrPutInATransferOrderNeverBoth() throws Exception {
        Company company = books();
        String payment = post(company, payment(company, "2026-01-11", "1000000"));
        RequestPostProcessor treasury = company.as(TREASURY);
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> (next.getAndIncrement() == 0
                                ? reverse(PAYMENTS, payment, "2026-01-20", company.asPaymentMaker())
                                : mvc.perform(postJson(ORDERS, order(company, payment))
                                        .with(treasury)))
                        .andReturn()
                        .getResponse()
                        .getStatus());

        List<Integer> statuses = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .sorted()
                .toList();
        assertThat(statuses).isIn(List.of(201, 409), List.of(201, 422));
    }

    // ---- Điều kiện

    @Test
    void onlyAPostedOriginalIsReversedOnceWithAReasonAndADateNotBeforeIt() throws Exception {
        Company company = books();
        RequestPostProcessor maker = company.asReceiptMaker();
        String draft = idOf(mvc.perform(postJson(RECEIPTS, receipt(company, "2026-01-11", "1000000"))
                        .with(maker))
                .andReturn());
        reverse(RECEIPTS, draft, "2026-01-20", maker)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(NOT_REVERSIBLE));

        String receipt = post(company, receipt(company, "2026-01-11", "1000000"));
        String path = RECEIPTS + "/" + receipt + "/reverse";
        mvc.perform(postJson(path, "{\"docDate\":\"2026-01-20\",\"reason\":\"  ngắn    \"}")
                        .with(maker))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        reverse(RECEIPTS, receipt, "2026-01-10", maker)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("docDate"));
        reverse(RECEIPTS, receipt, "2026-01-20", company.asReceiptApprover()).andExpect(status().isForbidden());
        reverse(
                        RECEIPTS,
                        receipt,
                        "2026-01-20",
                        authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), RECEIPT_MAKER)))
                .andExpect(status().isNotFound());

        String reversal = idOf(mvc.perform(postJson(path, "{\"reason\":\"Khách chuyển nhầm tài khoản\"}")
                        .with(maker))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.docDate").value("2026-06-01"))
                .andReturn());
        reverse(RECEIPTS, receipt, "2026-01-20", maker)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-ALREADY-REVERSED"));
        String uri = RECEIPTS + "/" + reversal;
        mvc.perform(put(uri).header("If-Match", etagOf(uri, maker))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(company, "2026-01-20", "1"))
                        .with(maker))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));
        mvc.perform(delete(uri).header("If-Match", etagOf(uri, maker)).with(maker))
                .andExpect(status().isNoContent());

        reversal = idOf(reverse(RECEIPTS, receipt, "2026-01-20", maker)
                .andExpect(status().isCreated())
                .andReturn());
        approve(company, RECEIPTS, reversal);
        processor.processBatch();
        reverse(RECEIPTS, reversal, "2026-01-21", maker)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(NOT_REVERSIBLE));
    }

    @Test
    void aDeactivatedCustomerDoesNotBlockTheReversalAndApprovalNeedsTwoFactorLogin() throws Exception {
        Company company = books();
        String receipt = post(company, receipt(company, "2026-01-11", "1000000"));
        RequestPostProcessor partnerKeeper = company.as("masterdata.customer:read", "masterdata.customer:update");
        String customer = "/api/customers/" + company.customer();
        mvc.perform(postJson(customer + "/deactivate", "{}")
                        .header("If-Match", etagOf(customer, partnerKeeper))
                        .with(partnerKeeper))
                .andExpect(status().isOk());

        String reversal = idOf(reverse(RECEIPTS, receipt, "2026-01-20", company.asReceiptMaker())
                .andExpect(status().isCreated())
                .andReturn());
        String uri = RECEIPTS + "/" + reversal;
        mvc.perform(postJson(uri + "/submit", "{}").with(company.asReceiptMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etagOf(uri, company.asReceiptMaker()))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), RECEIPT_APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etagOf(uri, company.asReceiptMaker()))
                        .with(company.asReceiptApprover()))
                .andExpect(status().isOk());
        processor.processBatch();
        assertThat(balance(company, "131")).isEqualTo("0");
    }

    // ---- Lệnh chuyển tiền và sao kê

    @Test
    void aPaymentWaitingInATransferOrderIsNotReversedAndAReversedOneIsNotTransferred() throws Exception {
        Company company = books();
        RequestPostProcessor treasury = company.as(TREASURY);
        String waiting = post(company, payment(company, "2026-01-11", "1000000"));
        String order =
                idOf(mvc.perform(postJson(ORDERS, order(company, waiting)).with(treasury))
                        .andExpect(status().isCreated())
                        .andReturn());
        reverse(PAYMENTS, waiting, "2026-01-20", company.asPaymentMaker())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("chưa xuất tệp")));
        mvc.perform(postJson(ORDERS + "/" + order + "/exports", "{}")
                        .header("If-Match", etagOf(ORDERS + "/" + order, treasury))
                        .with(treasury))
                .andExpect(status().isCreated());
        reverse(PAYMENTS, waiting, "2026-01-20", company.asPaymentMaker())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("sao kê chưa khớp")));

        // Sao kê cho biết tiền đã đi thật: từ đây phiếu đảo ghi lần ngân hàng trả lại.
        String statement = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-1",
                        "1000000",
                        "0",
                        line("2026-05-12", "OUT", "1000000", "Chuyen tien NCC", "R1")));
        match(company, statement, lineIds(company, statement).get(0), waiting).andExpect(status().isOk());
        String reversal = idOf(reverse(PAYMENTS, waiting, "2026-01-20", company.asPaymentMaker())
                .andExpect(status().isCreated())
                .andReturn());
        approve(company, PAYMENTS, reversal);

        String typo = post(company, payment(company, "2026-01-12", "2000000"));
        reverse(PAYMENTS, typo, "2026-01-20", company.asPaymentMaker()).andExpect(status().isCreated());
        for (String id : List.of(typo, reversal)) {
            mvc.perform(postJson(ORDERS, order(company, id)).with(treasury))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errors[0].message").value(containsString("phiếu đảo")));
        }
        mvc.perform(get(ORDERS + "/candidates?cashAccountId=" + company.bank()).with(treasury))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void statementLinesMatchReversalsAgainstTheDirectionOfTheOriginal() throws Exception {
        Company company = books();
        String receipt = post(company, receipt(company, "2026-01-11", "3000000"));
        String payment = post(company, payment(company, "2026-01-12", "5000000"));
        String receiptReversal = reversed(company, RECEIPTS, receipt, company.asReceiptMaker());
        String paymentReversal = reversed(company, PAYMENTS, payment, company.asPaymentMaker());
        String statement = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-1",
                        "5000000",
                        "5000000",
                        line("2026-05-10", "IN", "3000000", "KH tra tien PT-2026-000001", "R1"),
                        line("2026-05-12", "OUT", "5000000", "Thanh toan PC 2026 000001", "R2"),
                        line("2026-05-13", "IN", "5000000", "Hoan tra PC-2026-000001 sai ten", "R3"),
                        line("2026-05-14", "OUT", "3000000", "Tra lai khach PT-2026-000002", "R4")));
        List<String> lines = lineIds(company, statement);
        mvc.perform(get(STATEMENTS + "/" + statement + "/lines/" + lines.get(0) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$[0].docType").value("RECEIPT"))
                .andExpect(jsonPath("$[0].reversed").value(true));

        mvc.perform(postJson(STATEMENTS + "/" + statement + "/auto-match", "{}").with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matched").value(4));

        List<String> expected = List.of(
                "RECEIPT " + receipt,
                "PAYMENT " + payment,
                "PAYMENT_REVERSAL " + paymentReversal,
                "RECEIPT_REVERSAL " + receiptReversal);
        for (int i = 0; i < 4; i++) {
            String[] doc = expected.get(i).split(" ");
            mvc.perform(get(STATEMENTS + "/" + statement + "/lines/" + lines.get(i))
                            .with(company.asAccountant()))
                    .andExpect(jsonPath("$.matchedDocType").value(doc[0]))
                    .andExpect(jsonPath("$.matchedDocId").value(doc[1]));
        }
        // Người chỉ xem được phiếu thu không khớp được phiếu chi đảo.
        String second = importStatement(
                company,
                statement(
                        company.otherBank(),
                        "SK-2",
                        "0",
                        "5000000",
                        line("2026-05-13", "IN", "5000000", "Hoan tra PC-2026-000001", "R9")));
        mvc.perform(postJson(STATEMENTS + "/" + second + "/auto-match", "{}")
                        .with(company.as(
                                "finance.bank-statement:read",
                                "finance.bank-statement:update",
                                "finance.receipt:read")))
                .andExpect(jsonPath("$.remaining[0].reason").value("NO_PERMISSION"));
    }

    // ---- Dữ liệu

    /** Doanh nghiệp có năm tài chính 2026 và quy tắc hạch toán mặc định. */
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

    private static String receipt(Company company, String date, String amount, String... lines) {
        return receiptBody(company, company.bank(), amount, date, "")
                .replace("\"lines\":[]", "\"lines\":[" + String.join(",", lines) + "]");
    }

    private static String payment(Company company, String date, String amount, String... lines) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date + "\",\"cashAccountId\":\""
                + company.bank() + "\",\"supplierId\":\"" + company.supplier()
                + "\",\"payeeName\":\"Trần Văn B\",\"supplierBankAccountId\":\"" + company.supplierAccount()
                + "\",\"amount\":\"" + amount + "\",\"description\":\"Trả tiền hàng\",\"lines\":["
                + String.join(",", lines) + "]}";
    }

    private static String allocation(UUID document, String amount) {
        return "{\"settleDocType\":\"" + VOUCHER + "\",\"settleDocId\":\"" + document + "\",\"amount\":\"" + amount
                + "\"}";
    }

    private static String order(Company company, String payment) {
        return "{\"cashAccountId\":\"" + company.bank() + "\",\"orderDate\":\"2026-06-01\",\"paymentIds\":[\"" + payment
                + "\"]}";
    }

    /** Lập, duyệt và hạch toán một phiếu thu hoặc phiếu chi. */
    private String post(Company company, String body) throws Exception {
        String id = body.contains("customerId") ? approvedReceipt(company, body) : approvedPayment(company, body);
        processor.processBatch();
        return id;
    }

    private String reversed(Company company, String path, String original, RequestPostProcessor maker)
            throws Exception {
        String id = idOf(reverse(path, original, "2026-01-20", maker)
                .andExpect(status().isCreated())
                .andReturn());
        approve(company, path, id);
        return id;
    }

    private ResultActions reverse(String path, String original, String date, RequestPostProcessor user)
            throws Exception {
        return mvc.perform(postJson(
                        path + "/" + original + "/reverse",
                        "{\"docDate\":\"" + date + "\",\"reason\":\" Thu nhầm khách hàng khác \"}")
                .with(user));
    }

    private ResultActions approve(Company company, String path, String id) throws Exception {
        boolean receipt = path.equals(RECEIPTS);
        RequestPostProcessor maker = receipt ? company.asReceiptMaker() : company.asPaymentMaker();
        RequestPostProcessor approver = receipt ? company.asReceiptApprover() : company.asPaymentApprover();
        mvc.perform(postJson(path + "/" + id + "/submit", "{}").with(maker)).andExpect(status().isOk());
        return mvc.perform(postJson(path + "/" + id + "/approve", "{}")
                        .header("If-Match", etagOf(path + "/" + id, approver))
                        .with(approver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    /** Công nợ nhập tay: Nợ 131 / Có 511, hoặc Nợ 511 / Có 331. */
    private void postDebt(Company company, UUID document, String account, String amount, String date) {
        boolean receivable = account.equals("131");
        BigDecimal value = new BigDecimal(amount);
        BigDecimal zero = BigDecimal.ZERO;
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse(date),
                        LedgerSource.MANUAL,
                        VOUCHER,
                        document,
                        null,
                        null,
                        null,
                        "Công nợ nhập tay",
                        List.of(
                                new LedgerLine(
                                        account,
                                        receivable ? value : zero,
                                        receivable ? zero : value,
                                        null,
                                        receivable ? PartnerType.CUSTOMER : PartnerType.SUPPLIER,
                                        receivable ? company.customer() : company.supplier(),
                                        null),
                                new LedgerLine(
                                        "511",
                                        receivable ? zero : value,
                                        receivable ? value : zero,
                                        null,
                                        null,
                                        null,
                                        null)))));
    }

    private String clearByHand(Company company, String moneyDocument, UUID debt, String amount) throws Exception {
        String money = openItem(company, "source_doc_type <> 'JOURNAL_VOUCHER'", UUID.fromString(moneyDocument));
        String other = openItem(company, "source_doc_type = 'JOURNAL_VOUCHER'", debt);
        MvcResult created = mvc.perform(postJson(
                                CLEARINGS,
                                "{\"items\":[{\"openItemId\":\"" + money + "\",\"amount\":\"" + amount
                                        + "\"},{\"openItemId\":\"" + other + "\",\"amount\":\"" + amount + "\"}]}")
                        .with(company.as(CLERK)))
                .andExpect(status().isCreated())
                .andReturn();
        return json.readTree(created.getResponse().getContentAsString())
                .get("clearing")
                .get("id")
                .asString();
    }

    private void cancelClearing(Company company, String clearing) throws Exception {
        mvc.perform(postJson(CLEARINGS + "/" + clearing + "/cancel", "{\"reason\":\"Khớp nhầm khoản tiền khác\"}")
                        .header("If-Match", etagOf(CLEARINGS + "/" + clearing, company.as(CLERK)))
                        .with(company.as(CLERK)))
                .andExpect(status().isOk());
    }

    // ---- So số

    private void assertReceivable(
            Company company,
            UUID invoice,
            String invoiceOpen,
            String receipt,
            String prepaid,
            String receivable,
            String bank) {
        assertThat(open(company, VOUCHER, invoice)).as("hóa đơn còn mở").isEqualTo(invoiceOpen);
        if (receipt != null) {
            assertThat(open(company, "RECEIPT", UUID.fromString(receipt)))
                    .as("ứng trước còn mở")
                    .isEqualTo(prepaid);
        }
        assertThat(balance(company, "131")).as("số dư 131").isEqualTo(receivable);
        assertThat(balance(company, "112")).as("số dư ngân hàng").isEqualTo(bank);
    }

    private void assertPayable(
            Company company,
            UUID first,
            String firstOpen,
            UUID second,
            String secondOpen,
            String payment,
            String prepaid,
            String payable) {
        assertThat(open(company, VOUCHER, first)).as("M1 còn mở").isEqualTo(firstOpen);
        assertThat(open(company, VOUCHER, second)).as("M2 còn mở").isEqualTo(secondOpen);
        assertThat(open(company, "PAYMENT", UUID.fromString(payment)))
                .as("ứng trước còn mở")
                .isEqualTo(prepaid);
        assertThat(balance(company, "331")).as("số dư 331").isEqualTo(payable);
    }

    private String open(Company company, String docType, UUID document) {
        return inTenant(
                company,
                () -> jdbc.sql(
                                "select sum(open_amount) from acc.open_item where source_doc_type = :type and source_doc_id = :id")
                        .param("type", docType)
                        .param("id", document)
                        .query(BigDecimal.class)
                        .single()
                        .toPlainString());
    }

    private String openItem(Company company, String condition, UUID document) {
        return inTenant(
                company,
                () -> jdbc.sql("select id::text from acc.open_item where open_amount > 0 and source_doc_id = :id and "
                                + condition)
                        .param("id", document)
                        .query(String.class)
                        .single());
    }

    /** Số dư Nợ trừ Có. */
    private String balance(Company company, String account) {
        return inTenant(
                company,
                () -> jdbc.sql(
                                "select coalesce(sum(debit - credit), 0) from acc.journal_line where system_code = :account")
                        .param("account", account)
                        .query(BigDecimal.class)
                        .single()
                        .toPlainString());
    }

    private List<String> clearings(Company company) {
        return inTenant(
                company,
                () -> jdbc.sql("select kind || ' ' || status || ' ' || amount from acc.clearing order by created_at")
                        .query(String.class)
                        .list());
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
