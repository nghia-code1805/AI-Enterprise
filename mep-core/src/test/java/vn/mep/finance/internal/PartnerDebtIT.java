package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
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
import vn.mep.accounting.internal.gl.OpenItemOrigin;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.TenantFixtures;

/**
 * Phiếu thu, phiếu chi đóng đúng khoản nợ và không đóng quá số còn nợ (thiết kế giao diện C3, TK-283 đến TK-285), sổ quỹ (TK-292) và bản in
 * 01-TT, 02-TT (TK-295), trên PostgreSQL thật.
 */
class PartnerDebtIT extends BankStatementTestSupport {

    private static final String OPEN_ITEM = "OPEN_ITEM";
    private static final String EXCEEDS = "MEP-FIN-EXCEEDS-OPEN-AMOUNT";
    private static final LocalDate START = LocalDate.of(2026, 5, 1);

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

    // ---- Nợ đầu kỳ

    @Test
    void aReceiptClosesTheOpeningInvoiceItNamesAndItsReversalOpensThatOneAgain() throws Exception {
        Company company = books();
        opening(company, "131", company.customer(), true, "10000000", "20000000", "30000000");
        JsonNode debts = debts(company, RECEIPTS + "/open-debts?customerId=" + company.customer());
        assertThat(debts.size()).isEqualTo(3);
        assertThat(texts(debts, "docNo")).containsExactly("HD-1", "HD-2", "HD-3");
        assertThat(texts(debts, "settleDocType")).containsOnly(OPEN_ITEM);
        assertThat(texts(debts, "sourceDocType")).containsOnly("OPENING_BALANCE");
        String second = debts.get(1).get("settleDocId").asString();

        String receipt = approvedReceipt(
                company, receipt(company, company.cashBox(), "25000000", line(OPEN_ITEM, second, "20000000")));
        assertThat(debts(company, RECEIPTS + "/open-debts?customerId=" + company.customer())
                        .get(1)
                        .get("heldAmount")
                        .asString())
                .as("phiếu đã duyệt chưa vào sổ vẫn giữ chỗ")
                .isEqualTo("20000000");
        mvc.perform(get(RECEIPTS + "/" + receipt).with(company.asReceiptMaker()))
                .andExpect(jsonPath("$.lines[0].openItem.sourceDocType").value("OPENING_BALANCE"))
                .andExpect(jsonPath("$.lines[0].openItem.docNo").value("HD-2"));
        processor.processBatch();

        assertThat(openAmounts(company, "OPENING_BALANCE"))
                .isEqualTo(Map.of("HD-1", "10000000", "HD-2", "0", "HD-3", "30000000"));
        assertThat(openAmounts(company, "RECEIPT").values())
                .as("tiền thừa là tiền trả trước")
                .containsExactly("5000000");
        assertThat(texts(debts(company, RECEIPTS + "/open-debts?customerId=" + company.customer()), "docNo"))
                .containsExactly("HD-1", "HD-3");

        String reversal = idOf(mvc.perform(postJson(
                                RECEIPTS + "/" + receipt + "/reverse",
                                "{\"docDate\":\"2026-05-20\",\"reason\":\"Thu nhầm của khách khác\"}")
                        .with(company.asReceiptMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        submitReceipt(company, reversal).andExpect(status().isOk());
        approveReceipt(company, reversal);
        processor.processBatch();
        assertThat(openAmounts(company, "OPENING_BALANCE"))
                .isEqualTo(Map.of("HD-1", "10000000", "HD-2", "20000000", "HD-3", "30000000"));
    }

    @Test
    void aPaymentClosesTheOpeningInvoiceOfTheSupplierItNames() throws Exception {
        Company company = books();
        opening(company, "331", company.supplier(), false, "10000000", "20000000");
        JsonNode debts = debts(company, PAYMENTS + "/open-debts?supplierId=" + company.supplier());
        String second = debts.get(1).get("settleDocId").asString();

        String payment = approvedPayment(
                company, payment(company, company.bank(), "20000000", line(OPEN_ITEM, second, "20000000")));
        processor.processBatch();

        assertThat(openAmounts(company, "OPENING_BALANCE")).isEqualTo(Map.of("HD-1", "10000000", "HD-2", "0"));
        mvc.perform(get(PAYMENTS + "?from=2026-05-01&to=2026-05-31&settleDocId=" + second)
                        .with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(payment));
    }

    // ---- Không trả hai lần

    @Test
    void twoPaymentsOfOneInvoiceSubmittedTogetherLetOnlyOneThrough() throws Exception {
        Company company = books();
        UUID invoice = UUID.randomUUID();
        payable(company, invoice, "10000000");
        String body = payment(company, company.bank(), "10000000", line("SUPPLIER_INVOICE", invoice, "10000000"));
        List<String> payments = List.of(draftPayment(company, body), draftPayment(company, body));
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> submitPayment(company, payments.get(next.getAndIncrement()))
                        .andReturn()
                        .getResponse()
                        .getStatus());

        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .containsExactlyInAnyOrder(200, 409);
    }

    @Test
    void anApprovedPaymentStillCountsAndSoDoesAnInvoiceAlreadyPaid() throws Exception {
        Company company = books();
        UUID invoice = UUID.randomUUID();
        payable(company, invoice, "10000000");
        approvedPayment(
                company, payment(company, company.bank(), "6000000", line("SUPPLIER_INVOICE", invoice, "6000000")));

        String tooMuch = draftPayment(
                company, payment(company, company.bank(), "5000000", line("SUPPLIER_INVOICE", invoice, "5000000")));
        submitPayment(company, tooMuch)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EXCEEDS))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].amount"))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("4000000")))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("đang giữ 6000000")));
        processor.processBatch();
        approvedPayment(
                company, payment(company, company.bank(), "4000000", line("SUPPLIER_INVOICE", invoice, "4000000")));
        processor.processBatch();
        assertThat(openAmounts(company, "SUPPLIER_INVOICE").values()).containsExactly("0");
        submitPayment(company, tooMuch)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EXCEEDS));
    }

    @Test
    void aDocumentNotYetInTheBooksOnlyWarns() throws Exception {
        Company company = books();
        String id = idOf(mvc.perform(postJson(
                                RECEIPTS,
                                receipt(
                                        company,
                                        company.cashBox(),
                                        "7000000",
                                        line("SALES_INVOICE", UUID.randomUUID(), "7000000")))
                        .with(company.asReceiptMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.warnings[0]").value(containsString("chưa vào sổ công nợ")))
                .andReturn());
        submitReceipt(company, id).andExpect(status().isOk());
    }

    // ---- Phiếu thu ngân hàng của kế toán viên

    @Test
    void anAccountantReceivesIntoTheBankButNeverIntoTheCashBox() throws Exception {
        Company company = books();
        RequestPostProcessor accountant = company.as("finance.receipt:read", "finance.bank-receipt:create");
        String id = idOf(mvc.perform(postJson(RECEIPTS, receipt(company, company.bank(), "1000000"))
                        .with(accountant))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(RECEIPTS, receipt(company, company.cashBox(), "1000000"))
                        .with(accountant))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(containsString("không phải tiền mặt")));
        // Không đổi được phiếu của ngân hàng thành phiếu tiền mặt.
        mvc.perform(put(RECEIPTS + "/" + id)
                        .header("If-Match", etagOf(RECEIPTS + "/" + id, accountant))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(company, company.cashBox(), "1000000"))
                        .with(accountant))
                .andExpect(status().isForbidden());
        String cash = idOf(mvc.perform(postJson(RECEIPTS, receipt(company, company.cashBox(), "1000000"))
                        .with(company.asReceiptMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(RECEIPTS + "/" + cash + "/submit", "{}").with(accountant))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(RECEIPTS + "/" + id + "/submit", "{}").with(accountant))
                .andExpect(status().isOk());
        mvc.perform(get(RECEIPTS + "?from=2026-05-01&to=2026-05-31&cashAccountId=" + company.bank() + "&q=nguyen van a")
                        .with(accountant))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id));
    }

    // ---- Sổ quỹ

    @Test
    void theCashBookFollowsTheLedger() throws Exception {
        Company company = books();
        opening(company, "131", company.customer(), true, "10000000");
        approvedReceipt(company, receipt(company, company.cashBox(), "3000000"));
        approvedReceipt(company, receipt(company, company.cashBox(), "2000000"));
        processor.processBatch();
        String spent = payment(company, company.cashBox(), "1000000")
                .replace(",\"supplierBankAccountId\":\"" + company.supplierAccount() + "\"", "");
        approvedPayment(company, spent);
        processor.processBatch();
        RequestPostProcessor reader = company.as("finance.cash-account:read");

        String uri = CASH + "/" + company.cashBox() + "/ledger?from=2026-05-02&to=2026-05-31";
        mvc.perform(get(uri).with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.opening").value("0"))
                .andExpect(jsonPath("$.received").value("5000000"))
                .andExpect(jsonPath("$.paid").value("1000000"))
                .andExpect(jsonPath("$.closing").value("4000000"))
                .andExpect(jsonPath("$.entries.items.length()").value(3))
                .andExpect(jsonPath("$.entries.items[1].balance").value("5000000"))
                .andExpect(jsonPath("$.entries.items[2].docNo").value("PC-2026-000001"))
                .andExpect(jsonPath("$.entries.items[2].balance").value("4000000"));
        String cursor = json.readTree(mvc.perform(get(uri + "&size=2").with(reader))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("entries")
                .get("nextCursor")
                .asString();
        mvc.perform(get(uri + "&size=2&cursor=" + cursor).with(reader))
                .andExpect(jsonPath("$.entries.items.length()").value(1))
                .andExpect(jsonPath("$.entries.items[0].balance").value("4000000"))
                .andExpect(jsonPath("$.entries.nextCursor").doesNotExist());
        mvc.perform(get(CASH + "/" + company.cashBox() + "/ledger?from=2026-05-02&to=2027-05-02")
                        .with(reader))
                .andExpect(status().isBadRequest());

        cashAccount(company, "TM-02", "CASH", "111", null, null);
        mvc.perform(get(CASH + "/balances?on=2026-05-31").with(reader))
                .andExpect(jsonPath("$[?(@.cashAccountId == '" + company.cashBox() + "')].balance")
                        .value("4000000"))
                .andExpect(jsonPath("$[?(@.cashAccountId == '" + company.cashBox() + "')].sharedWith[0]")
                        .value("TM-02"));
    }

    // ---- Bản in

    @Test
    void cashVouchersArePrintedAndBankOnesAreNot() throws Exception {
        Company company = books();
        String receipt = approvedReceipt(company, receipt(company, company.cashBox(), "1250000"));
        String text = pdf(RECEIPTS + "/" + receipt + "/pdf", company.asReceiptMaker());
        assertThat(text)
                .contains("01 - TT", "PHIẾU THU", "PT-2026-000001", "Nguyễn Văn A", "Thu tiền hàng", "1.250.000 đồng")
                .contains("Một triệu hai trăm năm mươi nghìn đồng", "Thủ quỹ", "Người nộp tiền");

        String payment = approvedPayment(
                company,
                payment(company, company.cashBox(), "900000")
                        .replace(",\"supplierBankAccountId\":\"" + company.supplierAccount() + "\"", ""));
        assertThat(pdf(PAYMENTS + "/" + payment + "/pdf", company.asPaymentMaker()))
                .contains("02 - TT", "PHIẾU CHI", "Trần Văn B", "Người nhận tiền");

        String bank = approvedReceipt(company, receipt(company, company.bank(), "1000000"));
        mvc.perform(get(RECEIPTS + "/" + bank + "/pdf").with(company.asReceiptMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("quỹ tiền mặt")));
    }

    // ---- Công cụ

    private String pdf(String uri, RequestPostProcessor user) throws Exception {
        byte[] file = mvc.perform(get(uri).with(user))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        try (PDDocument document = Loader.loadPDF(file)) {
            return new PDFTextStripper().getText(document);
        }
    }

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

    /** Bút toán đầu kỳ: mỗi hóa đơn {@code HD-n} một dòng, chung một chứng từ như {@code OpeningBalanceService} ghi. */
    private void opening(Company company, String account, UUID partner, boolean debit, String... amounts) {
        List<LedgerLine> lines = new ArrayList<>();
        Map<Integer, OpenItemOrigin> origins = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < amounts.length; i++) {
            BigDecimal amount = new BigDecimal(amounts[i]);
            total = total.add(amount);
            lines.add(new LedgerLine(
                    account,
                    debit ? amount : BigDecimal.ZERO,
                    debit ? BigDecimal.ZERO : amount,
                    null,
                    debit ? PartnerType.CUSTOMER : PartnerType.SUPPLIER,
                    partner,
                    null));
            origins.put(i, new OpenItemOrigin("HD-" + (i + 1), LocalDate.of(2026, 4, 10 + i), null));
        }
        lines.add(new LedgerLine(
                "4118", debit ? BigDecimal.ZERO : total, debit ? total : BigDecimal.ZERO, null, null, null, null));
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        START,
                        LedgerSource.OPENING,
                        "OPENING_BALANCE",
                        UUID.randomUUID(),
                        "SDDK-2026-000001",
                        null,
                        null,
                        "Số dư đầu kỳ",
                        lines,
                        null,
                        origins)));
    }

    private void payable(Company company, UUID invoice, String amount) {
        BigDecimal value = new BigDecimal(amount);
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.of(2026, 5, 5),
                        LedgerSource.MANUAL,
                        "SUPPLIER_INVOICE",
                        invoice,
                        "HDMV-2026-000001",
                        null,
                        null,
                        "Mua hàng",
                        List.of(
                                new LedgerLine("6427", value, BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine(
                                        "331",
                                        BigDecimal.ZERO,
                                        value,
                                        null,
                                        PartnerType.SUPPLIER,
                                        company.supplier(),
                                        null)))));
    }

    private static String line(String type, Object document, String amount) {
        return "{\"settleDocType\":\"" + type + "\",\"settleDocId\":\"" + document + "\",\"amount\":\"" + amount
                + "\"}";
    }

    private static String receipt(Company company, UUID cash, String amount, String... lines) {
        return receiptBody(company, cash, amount)
                .replace("\"lines\":[]", "\"lines\":[" + String.join(",", lines) + "]");
    }

    private static String payment(Company company, UUID cash, String amount, String... lines) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"2026-05-12\",\"cashAccountId\":\"" + cash
                + "\",\"supplierId\":\"" + company.supplier() + "\",\"payeeName\":\"Trần Văn B\""
                + ",\"supplierBankAccountId\":\"" + company.supplierAccount() + "\",\"amount\":\"" + amount
                + "\",\"description\":\"Trả tiền hàng\",\"lines\":[" + String.join(",", lines) + "]}";
    }

    private String draftPayment(Company company, String body) throws Exception {
        return idOf(mvc.perform(postJson(PAYMENTS, body).with(company.asPaymentMaker()))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private ResultActions submitPayment(Company company, String id) throws Exception {
        return mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asPaymentMaker()));
    }

    private ResultActions submitReceipt(Company company, String id) throws Exception {
        return mvc.perform(postJson(RECEIPTS + "/" + id + "/submit", "{}").with(company.asReceiptMaker()));
    }

    private void approveReceipt(Company company, String id) throws Exception {
        mvc.perform(postJson(RECEIPTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etagOf(RECEIPTS + "/" + id, company.asReceiptApprover()))
                        .with(company.asReceiptApprover()))
                .andExpect(status().isOk());
    }

    private JsonNode debts(Company company, String uri) throws Exception {
        return json.readTree(mvc.perform(get(uri).with(company.as("finance.receipt:create", "finance.payment:create")))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private static List<String> texts(JsonNode rows, String field) {
        List<String> values = new ArrayList<>();
        rows.forEach(row -> values.add(row.get(field).asString()));
        return values;
    }

    /** Số còn mở theo số chứng từ; một phiếu có nhiều khoản (phần đóng nợ, phần trả trước) thì cộng lại. */
    private Map<String, String> openAmounts(Company company, String docType) {
        Map<String, String> amounts = new HashMap<>();
        inTenant(company, () -> {
            jdbc.sql("select source_doc_no, sum(open_amount) from acc.open_item where source_doc_type = :type"
                            + " group by source_doc_no")
                    .param("type", docType)
                    .query(rs -> {
                        amounts.put(
                                rs.getString(1),
                                rs.getBigDecimal(2).stripTrailingZeros().toPlainString());
                    });
            return Boolean.TRUE;
        });
        return amounts;
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
