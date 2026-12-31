package vn.mep.accounting.internal.openitem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.gl.SettledDocument;
import vn.mep.accounting.internal.posting.PostingProbeHandler;
import vn.mep.accounting.internal.posting.PostingProbeTarget;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Công nợ mở và khớp công nợ (ADR 0034) trên PostgreSQL thật: mỗi dòng 131/331 là một khoản mở, khớp đích danh theo chứng từ
 * (bất kể bên nào ghi trước), khớp khi đảo, khớp tay và hủy qua API, cách ly tenant, khớp đồng thời không vượt số còn mở, và
 * đường sự kiện có dòng quy tắc chỉ đích danh. Bút toán ghi thẳng qua {@link GeneralLedger#post} như mọi nguồn ghi sổ.
 */
@MepWorkerIntegrationTest
class OpenItemIT {

    private static final String INVOICE = "TST_INVOICE";
    private static final String RECEIPT = "TST_RECEIPT";

    private static final String[] CHIEF = {
        "accounting.period:read",
        "accounting.period:create",
        "accounting.posting-rule:read",
        "accounting.posting-rule:create",
        "accounting.posting-event:read",
        "accounting.posting-event:post",
        "accounting.open-item:read",
        "accounting.open-item:update",
        "accounting.open-item:cancel"
    };
    private static final String[] READER = {"accounting.open-item:read"};
    private static final String[] PARTNER_MAKER = {
        "masterdata.customer:read",
        "masterdata.customer:create",
        "masterdata.supplier:read",
        "masterdata.supplier:create"
    };
    private static final String[] PARTNER_APPROVER = {
        "masterdata.customer:read",
        "masterdata.customer:approve",
        "masterdata.supplier:read",
        "masterdata.supplier:approve"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    PlatformApi platform;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private record Company(UUID tenant, UUID orgUnit, UUID chief) {

        RequestPostProcessor as(String... permissions) {
            return authentication(TestPrincipals.user(tenant, chief, permissions));
        }

        RequestPostProcessor asChief() {
            return as(CHIEF);
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-01T03:00:00Z"));
    }

    @Test
    void aReceiptNamingItsInvoiceClosesItAndAnOverpaymentStaysOpen() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH-OI1");
        UUID invoice = UUID.randomUUID();
        post(
                company,
                INVOICE,
                invoice,
                "2026-03-05",
                LocalDate.parse("2026-04-04"),
                null,
                customerLine("131", "1000000", "0", customer, null),
                line("511", "0", "1000000"));

        Map<String, Object> invoiceItem = item(company, INVOICE, invoice);
        assertThat(invoiceItem.get("side")).isEqualTo("DEBIT");
        assertThat(invoiceItem.get("status")).isEqualTo("OPEN");
        assertThat(invoiceItem.get("due_date")).hasToString("2026-04-04");

        UUID receipt1 = UUID.randomUUID();
        post(
                company,
                RECEIPT,
                receipt1,
                "2026-03-20",
                null,
                null,
                line("112", "600000", "0"),
                customerLine("131", "0", "600000", customer, invoice));
        assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("400000");
        assertThat(item(company, RECEIPT, receipt1).get("status")).isEqualTo("CLEARED");
        assertThat(clearings(company, "REFERENCE")).isEqualTo(1);

        UUID receipt2 = UUID.randomUUID();
        post(
                company,
                RECEIPT,
                receipt2,
                "2026-03-25",
                null,
                null,
                line("112", "500000", "0"),
                customerLine("131", "0", "500000", customer, invoice));
        assertThat(item(company, INVOICE, invoice).get("status")).isEqualTo("CLEARED");
        assertThat(openAmount(company, RECEIPT, receipt2))
                .as("trả thừa nằm lại làm khoản mở")
                .isEqualByComparingTo("100000");

        assertBalancesMatchLedger(company, customer);
    }

    /** LO-54, TK-296: chia tuổi nợ tính tới hôm nay (01/06/2026); tiền trả trước để riêng, không trừ vào nợ. */
    @Test
    void debtsAreSummedByPartnerAndAge() throws Exception {
        Company company = company();
        UUID late = customer(company, "KH-TN1");
        UUID early = customer(company, "KH-TN2");
        UUID supplier = supplier(company, "NCC-TN");
        Object[][] debts = {
            {"2026-06-01", "1000"}, // tới hạn hôm nay: chưa quá hạn
            {"2026-05-31", "20"}, // quá 1 ngày
            {"2026-05-02", "30"}, // quá 30 ngày
            {"2026-05-01", "400"}, // quá 31 ngày
            {"2026-04-02", "500"}, // quá 60 ngày
            {"2026-04-01", "6000"}, // quá 61 ngày
            {"2026-03-03", "7000"}, // quá 90 ngày
            {"2026-03-02", "80000"}, // quá 91 ngày
            {null, "900000"}
        };
        for (Object[] debt : debts) {
            invoice(company, late, (String) debt[0], (String) debt[1]);
        }
        invoice(company, early, "2026-07-01", "5000000");
        post(
                company,
                RECEIPT,
                UUID.randomUUID(),
                "2026-03-20",
                null,
                null,
                line("112", "70", "0"),
                customerLine("131", "0", "70", early, null));
        post(
                company,
                "TST_BILL",
                UUID.randomUUID(),
                "2026-03-01",
                LocalDate.parse("2026-03-31"),
                null,
                line("511", "250", "0"),
                new LedgerLine(
                        "331", BigDecimal.ZERO, new BigDecimal("250"), null, PartnerType.SUPPLIER, supplier, null));

        String base = "/api/open-items/by-partner?partnerType=";
        mvc.perform(get(base + "CUSTOMER").with(company.as(READER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOf").value("2026-06-01"))
                .andExpect(jsonPath("$.partners.totalItems").value(2))
                .andExpect(jsonPath("$.partners.items[0].partnerId").value(late.toString()))
                .andExpect(jsonPath("$.partners.items[0].amounts.total").value("994950"))
                .andExpect(jsonPath("$.partners.items[0].amounts.notDue").value("1000"))
                .andExpect(jsonPath("$.partners.items[0].amounts.overdue1To30").value("50"))
                .andExpect(jsonPath("$.partners.items[0].amounts.overdue31To60").value("900"))
                .andExpect(jsonPath("$.partners.items[0].amounts.overdue61To90").value("13000"))
                .andExpect(jsonPath("$.partners.items[0].amounts.overdueOver90").value("80000"))
                .andExpect(jsonPath("$.partners.items[0].amounts.overdue").value("93950"))
                .andExpect(jsonPath("$.partners.items[0].amounts.noDueDate").value("900000"))
                .andExpect(jsonPath("$.partners.items[1].amounts.total").value("5000000"))
                .andExpect(jsonPath("$.partners.items[1].amounts.prepaid").value("70"))
                .andExpect(jsonPath("$.totals.total").value("5994950"))
                .andExpect(jsonPath("$.totals.prepaid").value("70"));
        mvc.perform(get(base + "CUSTOMER&sort=total,desc&size=1&page=1").with(company.as(READER)))
                .andExpect(jsonPath("$.partners.items.length()").value(1))
                .andExpect(jsonPath("$.partners.items[0].partnerId").value(late.toString()))
                .andExpect(jsonPath("$.totals.total").value("5994950"));
        mvc.perform(get(base + "CUSTOMER&overdueOnly=true").with(company.as(READER)))
                .andExpect(jsonPath("$.partners.totalItems").value(1))
                .andExpect(jsonPath("$.totals.total").value("994950"));
        mvc.perform(get(base + "SUPPLIER").with(company.as(READER)))
                .andExpect(jsonPath("$.partners.items[0].amounts.overdue61To90").value("250"));

        // Bộ lọc của danh sách khoản mở đếm cùng số khoản quá hạn.
        mvc.perform(get("/api/open-items?partnerType=CUSTOMER&side=DEBIT&overdue=true")
                        .with(company.as(READER)))
                .andExpect(jsonPath("$.totalItems").value(7));
        mvc.perform(get("/api/open-items?partnerType=CUSTOMER&side=CREDIT").with(company.as(READER)))
                .andExpect(jsonPath("$.totalItems").value(1));
    }

    private void invoice(Company company, UUID customer, @Nullable String dueDate, String amount) {
        post(
                company,
                INVOICE,
                UUID.randomUUID(),
                "2026-02-01",
                dueDate == null ? null : LocalDate.parse(dueDate),
                null,
                customerLine("131", amount, "0", customer, null),
                line("511", "0", amount));
    }

    @Test
    void aReceiptPostedBeforeItsInvoiceIsClosedWhenTheInvoiceArrives() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH-OI2");
        UUID invoice = UUID.randomUUID();
        UUID receipt = UUID.randomUUID();
        post(
                company,
                RECEIPT,
                receipt,
                "2026-03-01",
                null,
                null,
                line("112", "300000", "0"),
                customerLine("131", "0", "300000", customer, invoice));
        assertThat(item(company, RECEIPT, receipt).get("status")).isEqualTo("OPEN");

        post(
                company,
                INVOICE,
                invoice,
                "2026-03-02",
                null,
                null,
                customerLine("131", "1000000", "0", customer, null),
                line("511", "0", "1000000"));

        assertThat(item(company, RECEIPT, receipt).get("status")).isEqualTo("CLEARED");
        assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("700000");
        assertBalancesMatchLedger(company, customer);
    }

    @Test
    void reversingAnEntryClearsItsOpenItems() throws Exception {
        Company company = company();
        UUID supplier = supplier(company, "NCC-OI3");
        UUID bill = UUID.randomUUID();
        LedgerLine payable = new LedgerLine(
                "331", BigDecimal.ZERO, new BigDecimal("250000"), null, PartnerType.SUPPLIER, supplier, null);
        LedgerLine expense = line("511", "250000", "0");
        UUID original = post(company, "TST_BILL", bill, "2026-04-02", null, null, expense, payable);

        post(
                company,
                "TST_BILL_REVERSAL",
                UUID.randomUUID(),
                "2026-04-03",
                null,
                original,
                expense.reversed(),
                payable.reversed());

        assertThat(item(company, "TST_BILL", bill).get("status")).isEqualTo("CLEARED");
        assertThat(clearings(company, "REVERSAL")).isEqualTo(1);
        assertBalancesMatchLedger(company, supplier);
    }

    /** ADR 0067: chỉ gỡ lần khớp của bên đi đóng; đảo hóa đơn đã thu tiền thì phiếu thu vẫn đóng hóa đơn đó như ADR 0034. */
    @Test
    void reversingAPaidInvoiceKeepsTheReceiptClearingAndLeavesTheReversalOpen() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH01");
        UUID invoice = UUID.randomUUID();
        UUID receipt = UUID.randomUUID();
        UUID reversal = UUID.randomUUID();
        UUID entry = post(
                company,
                INVOICE,
                invoice,
                "2026-05-05",
                null,
                null,
                customerLine("131", "1000000", "0", customer, null),
                line("511", "0", "1000000"));
        post(
                company,
                RECEIPT,
                receipt,
                "2026-05-10",
                null,
                null,
                line("112", "1000000", "0"),
                customerLine("131", "0", "1000000", customer, invoice));

        post(
                company,
                INVOICE + "_REVERSAL",
                reversal,
                "2026-05-12",
                null,
                entry,
                customerLine("131", "0", "1000000", customer, null),
                line("511", "1000000", "0"));

        assertThat(inTenant(
                        company,
                        () -> jdbc.sql("select kind || ' ' || status from acc.clearing")
                                .query(String.class)
                                .list()))
                .containsExactly("REFERENCE ACTIVE");
        assertThat(openAmount(company, INVOICE, invoice)).isZero();
        assertThat(openAmount(company, RECEIPT, receipt)).isZero();
        assertThat(openAmount(company, INVOICE + "_REVERSAL", reversal)).isEqualByComparingTo("1000000");
        assertBalancesMatchLedger(company, customer);
    }

    @Test
    void receivableAndPayableLinesNeedAPartnerOfTheRightType() throws Exception {
        Company company = company();
        UUID supplier = supplier(company, "NCC-OI4");

        assertThat(problem(company, line("131", "100", "0"), line("511", "0", "100")))
                .hasValueSatisfying(error -> {
                    assertThat(error.errorCode().code()).isEqualTo("MEP-ACC-PARTNER-REQUIRED");
                    assertThat(error.violations())
                            .singleElement()
                            .satisfies(v -> assertThat(v.field()).isEqualTo("lines[0].partnerId"));
                });
        assertThat(problem(
                        company,
                        new LedgerLine(
                                "131",
                                new BigDecimal("100"),
                                BigDecimal.ZERO,
                                null,
                                PartnerType.SUPPLIER,
                                supplier,
                                null),
                        line("511", "0", "100")))
                .hasValueSatisfying(
                        error -> assertThat(error.errorCode().code()).isEqualTo("MEP-ACC-PARTNER-REQUIRED"));
        assertThat(problem(
                        company,
                        line("511", "100", "0"),
                        new LedgerLine(
                                "331",
                                BigDecimal.ZERO,
                                new BigDecimal("100"),
                                null,
                                PartnerType.SUPPLIER,
                                supplier,
                                null)))
                .isEmpty();
    }

    @Test
    void anAccountantClearsItemsByHandAndCancelsTheClearing() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH-OI5");
        UUID otherCustomer = customer(company, "KH-OI5B");
        UUID invoice = UUID.randomUUID();
        UUID receipt = UUID.randomUUID();
        UUID otherInvoice = UUID.randomUUID();
        post(
                company,
                INVOICE,
                invoice,
                "2026-05-02",
                null,
                null,
                customerLine("131", "1000000", "0", customer, null),
                line("511", "0", "1000000"));
        post(
                company,
                RECEIPT,
                receipt,
                "2026-05-03",
                null,
                null,
                line("112", "700000", "0"),
                customerLine("131", "0", "700000", customer, null));
        post(
                company,
                INVOICE,
                otherInvoice,
                "2026-05-04",
                null,
                null,
                customerLine("131", "50000", "0", otherCustomer, null),
                line("511", "0", "50000"));
        UUID invoiceItem = itemId(company, INVOICE, invoice);
        UUID receiptItem = itemId(company, RECEIPT, receipt);
        UUID otherItem = itemId(company, INVOICE, otherInvoice);

        mvc.perform(get("/api/open-items")
                        .param("partnerId", customer.toString())
                        .param("status", "OPEN")
                        .with(company.as(READER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].sourceDocId").value(invoice.toString()))
                .andExpect(jsonPath("$.items[0].openAmount").value("1000000"));

        // Sai: một khoản; vượt số còn mở; hai bên lệch; khác đối tượng; khoản không có; khoản lặp.
        clear(company, clearingBody("", item(invoiceItem, "100")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        clear(company, clearingBody("", item(invoiceItem, "800000"), item(receiptItem, "800000")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLEARING-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("items[1].amount"));
        clear(company, clearingBody("", item(invoiceItem, "700000"), item(receiptItem, "600000")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("items"));
        clear(company, clearingBody("", item(otherItem, "50000"), item(receiptItem, "50000")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("items[1].openItemId"));
        clear(company, clearingBody("", item(UUID.randomUUID(), "1"), item(receiptItem, "1")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("items[0].openItemId"));
        clear(company, clearingBody("", item(receiptItem, "1"), item(receiptItem, "1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("items[1].openItemId"));
        mvc.perform(postJson(
                                "/api/open-item-clearings",
                                clearingBody("", item(invoiceItem, "1"), item(receiptItem, "1")))
                        .with(company.as(READER)))
                .andExpect(status().isForbidden());

        MvcResult created = clear(
                        company,
                        clearingBody(" Đối chiếu tháng 5 ", item(invoiceItem, "700000"), item(receiptItem, "700000")))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.clearing.kind").value("MANUAL"))
                .andExpect(jsonPath("$.clearing.amount").value("700000"))
                .andExpect(jsonPath("$.clearing.note").value("Đối chiếu tháng 5"))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].openItem.sourceDocId").isNotEmpty())
                .andExpect(jsonPath("$.lines[1].openItem.sourceDocId").isNotEmpty())
                .andReturn();
        String clearingId = json.readTree(created.getResponse().getContentAsString())
                .get("clearing")
                .get("id")
                .asString();
        assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("300000");
        assertThat(item(company, RECEIPT, receipt).get("status")).isEqualTo("CLEARED");
        assertBalancesMatchLedger(company, customer);

        String cancelUri = "/api/open-item-clearings/" + clearingId + "/cancel";
        String reason = "{\"reason\":\"Khớp nhầm khoản thu của hợp đồng khác\"}";
        mvc.perform(postJson(cancelUri, reason).with(company.asChief())).andExpect(status().isPreconditionRequired());
        mvc.perform(postJson(cancelUri, "{\"reason\":\"  ngắn   \"}")
                        .header("If-Match", "\"0\"")
                        .with(company.asChief()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(cancelUri, reason).header("If-Match", "\"0\"").with(company.as(READER)))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(cancelUri, reason).header("If-Match", "\"0\"").with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.clearing.status").value("CANCELLED"))
                .andExpect(jsonPath("$.clearing.cancelReason").value("Khớp nhầm khoản thu của hợp đồng khác"));
        assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("1000000");
        assertThat(openAmount(company, RECEIPT, receipt)).isEqualByComparingTo("700000");
        mvc.perform(postJson(cancelUri, reason).header("If-Match", "\"0\"").with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
        mvc.perform(postJson(cancelUri, reason).header("If-Match", "\"1\"").with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLEARING-INVALID-STATE"));

        mvc.perform(get("/api/open-items/" + invoiceItem).with(company.as(READER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.item.status").value("OPEN"))
                .andExpect(jsonPath("$.clearings.length()").value(1))
                .andExpect(jsonPath("$.clearings[0].status").value("CANCELLED"));
        mvc.perform(get("/api/open-item-clearings")
                        .param("partnerId", customer.toString())
                        .with(company.as(READER)))
                .andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void otherTenantsNeitherSeeNorClearOpenItems() throws Exception {
        Company company = company();
        Company other = company();
        UUID customer = customer(company, "KH-OI6");
        UUID invoice = UUID.randomUUID();
        UUID receipt = UUID.randomUUID();
        post(
                company,
                INVOICE,
                invoice,
                "2026-05-02",
                null,
                null,
                customerLine("131", "1000", "0", customer, null),
                line("511", "0", "1000"));
        post(
                company,
                RECEIPT,
                receipt,
                "2026-05-03",
                null,
                null,
                line("112", "1000", "0"),
                customerLine("131", "0", "1000", customer, null));
        UUID invoiceItem = itemId(company, INVOICE, invoice);
        UUID receiptItem = itemId(company, RECEIPT, receipt);
        String clearingId = json.readTree(
                        clear(company, clearingBody("", item(invoiceItem, "1000"), item(receiptItem, "1000")))
                                .andExpect(status().isCreated())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .get("clearing")
                .get("id")
                .asString();

        mvc.perform(get("/api/open-items").with(other.as(READER)))
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get("/api/open-items/" + invoiceItem).with(other.as(READER)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/open-item-clearings").with(other.as(READER)))
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get("/api/open-item-clearings/" + clearingId).with(other.as(READER)))
                .andExpect(status().isNotFound());
        clear(other, clearingBody("", item(invoiceItem, "1"), item(receiptItem, "1")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLEARING-INVALID"));
        mvc.perform(postJson(
                                "/api/open-item-clearings/" + clearingId + "/cancel",
                                "{\"reason\":\"Thử hủy chéo tenant\"}")
                        .header("If-Match", "\"0\"")
                        .with(other.asChief()))
                .andExpect(status().isNotFound());
        assertThat(item(company, INVOICE, invoice).get("status")).isEqualTo("CLEARED");
    }

    /** Hai kế toán cùng khớp một hóa đơn với hai khoản thu khác nhau: khoản mở không bao giờ bị khớp quá số còn mở. */
    @Test
    void concurrentManualClearingsOfOneItemNeverOverclearIt() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH-OI7");
        UUID invoice = UUID.randomUUID();
        post(
                company,
                INVOICE,
                invoice,
                "2026-05-02",
                null,
                null,
                customerLine("131", "1000000", "0", customer, null),
                line("511", "0", "1000000"));
        List<UUID> receipts = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            UUID receipt = UUID.randomUUID();
            post(
                    company,
                    RECEIPT,
                    receipt,
                    "2026-05-03",
                    null,
                    null,
                    line("112", "800000", "0"),
                    customerLine("131", "0", "800000", customer, null));
            receipts.add(itemId(company, RECEIPT, receipt));
        }
        UUID invoiceItem = itemId(company, INVOICE, invoice);
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> mvc.perform(postJson(
                                        "/api/open-item-clearings",
                                        clearingBody(
                                                "",
                                                item(invoiceItem, "800000"),
                                                item(receipts.get(next.getAndIncrement()), "800000")))
                                .with(company.asChief()))
                        .andReturn()
                        .getResponse());

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsExactlyInAnyOrder(201, 422);
        assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("200000");
        assertBalancesMatchLedger(company, customer);
    }

    /**
     * Ghi sổ một khoản thu chỉ đích danh hóa đơn chạy cùng lúc với khớp tay hóa đơn đó: hai bên xếp hàng ở khóa đối tượng,
     * không bên nào khớp vượt số còn mở, không deadlock, và số dư công nợ vẫn bằng sổ cái.
     */
    @Test
    void postingAReceiptWhileAnAccountantClearsTheSameInvoiceKeepsTheBalance() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH-OI10");
        UUID invoice = UUID.randomUUID();
        UUID earlier = UUID.randomUUID();
        post(
                company,
                INVOICE,
                invoice,
                "2026-05-02",
                null,
                null,
                customerLine("131", "1000000", "0", customer, null),
                line("511", "0", "1000000"));
        post(
                company,
                RECEIPT,
                earlier,
                "2026-05-03",
                null,
                null,
                line("112", "600000", "0"),
                customerLine("131", "0", "600000", customer, null));
        UUID invoiceItem = itemId(company, INVOICE, invoice);
        UUID earlierItem = itemId(company, RECEIPT, earlier);
        UUID receipt = UUID.randomUUID();
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            if (next.getAndIncrement() == 0) {
                post(
                        company,
                        RECEIPT,
                        receipt,
                        "2026-05-04",
                        null,
                        null,
                        line("112", "600000", "0"),
                        customerLine("131", "0", "600000", customer, invoice));
                return 0;
            }
            return mvc.perform(postJson(
                                    "/api/open-item-clearings",
                                    clearingBody("", item(invoiceItem, "600000"), item(earlierItem, "600000")))
                            .with(company.asChief()))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        });

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        int manual = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .filter(value -> value != 0)
                .findFirst()
                .orElseThrow();
        if (manual == 201) {
            assertThat(item(company, INVOICE, invoice).get("status")).isEqualTo("CLEARED");
            assertThat(openAmount(company, RECEIPT, receipt)).isEqualByComparingTo("200000");
        } else {
            assertThat(manual)
                    .as("khoản thu ghi trước, khớp tay vượt số còn mở")
                    .isEqualTo(422);
            assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("400000");
        }
        assertBalancesMatchLedger(company, customer);
    }

    /** Dòng quy tắc chỉ đích danh: sự kiện thu tiền mang id hóa đơn, khoản thu khớp với hóa đơn đã ghi sổ (ADR 0034). */
    @Test
    void aPostingRuleLineSettlesTheDocumentNamedInTheEvent() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH-OI8");
        UUID invoice = UUID.randomUUID();
        post(
                company,
                INVOICE,
                invoice,
                "2026-03-05",
                null,
                null,
                customerLine("131", "900000", "0", customer, null),
                line("511", "0", "900000"));

        String badRule = "{\"eventCode\":\"" + PostingProbeHandler.EVENT_CODE
                + "\",\"effectiveFrom\":\"2026-01-01\",\"description\":\"Thu tiền\",\"lines\":["
                + "{\"side\":\"DEBIT\",\"accountCode\":\"112\",\"amountField\":\"total\",\"settleDocType\":\"" + INVOICE
                + "\",\"settleDocField\":\"invoiceId\"},"
                + "{\"side\":\"CREDIT\",\"accountCode\":\"131\",\"amountField\":\"total\",\"partnerType\":\"CUSTOMER\","
                + "\"partnerField\":\"customerId\",\"settleDocType\":\"" + INVOICE + "\"},"
                + "{\"side\":\"CREDIT\",\"accountCode\":\"3388\",\"amountField\":\"total\",\"partnerType\":\"CUSTOMER\","
                + "\"partnerField\":\"customerId\",\"settleDocType\":\"" + INVOICE
                + "\",\"settleDocField\":\"invoiceId\"}]}";
        mvc.perform(postJson("/api/posting-rules", badRule).with(company.asChief()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-POSTING-RULE-INVALID"))
                .andExpect(jsonPath("$.errors.length()").value(3))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].settleDocField"))
                .andExpect(jsonPath("$.errors[1].field").value("lines[1].settleDocField"))
                .andExpect(jsonPath("$.errors[2].field").value("lines[2].settleDocType"));
        String rule = "{\"eventCode\":\"" + PostingProbeHandler.EVENT_CODE
                + "\",\"effectiveFrom\":\"2026-01-01\",\"description\":\"Thu tiền\",\"lines\":["
                + "{\"side\":\"DEBIT\",\"accountCode\":\"112\",\"amountField\":\"total\"},"
                + "{\"side\":\"CREDIT\",\"accountCode\":\"131\",\"amountField\":\"total\",\"partnerType\":\"CUSTOMER\","
                + "\"partnerField\":\"customerId\",\"settleDocType\":\"" + INVOICE
                + "\",\"settleDocField\":\"invoiceId\"}]}";
        mvc.perform(postJson("/api/posting-rules", rule).with(company.asChief()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[1].settleDocType").value(INVOICE))
                .andExpect(jsonPath("$.lines[1].settleDocField").value("invoiceId"));

        UUID receipt = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentType", PostingProbeTarget.DOCUMENT_TYPE);
        payload.put("documentId", receipt.toString());
        payload.put("docNo", "PRB-2026-000001");
        payload.put("docDate", "2026-03-15");
        payload.put("dueDate", "2026-03-31");
        payload.put("orgUnitId", company.orgUnit().toString());
        payload.put("total", "400000");
        payload.put("customerId", customer.toString());
        payload.put("invoiceId", invoice.toString());
        inTenant(
                company, () -> platform.publish(PostingProbeHandler.EVENT_TYPE, "tst.posting_probe", receipt, payload));
        processor.processBatch();

        Map<String, Object> receiptItem = item(company, PostingProbeTarget.DOCUMENT_TYPE, receipt);
        assertThat(receiptItem.get("status")).isEqualTo("CLEARED");
        assertThat(receiptItem.get("settles_doc_id")).isEqualTo(invoice);
        assertThat(receiptItem.get("due_date")).hasToString("2026-03-31");
        assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("500000");
        assertBalancesMatchLedger(company, customer);
    }

    /**
     * Lớp chặn ở database: {@code mep_app} chỉ đổi được số còn mở (không sửa gì khác, không xóa), số còn mở nằm trong
     * {@code [0, amount]}, dòng của lần khớp chỉ thêm, và phiên của tenant khác không đọc, không ghi được bằng SQL viết tay.
     */
    @Test
    void theDatabaseKeepsOpenItemsAndClearingsIntactAndInsideTheirTenant() throws Exception {
        Company company = company();
        UUID customer = customer(company, "KH-OI9");
        UUID invoice = UUID.randomUUID();
        UUID receipt = UUID.randomUUID();
        post(
                company,
                INVOICE,
                invoice,
                "2026-05-02",
                null,
                null,
                customerLine("131", "1000", "0", customer, null),
                line("511", "0", "1000"));
        post(
                company,
                RECEIPT,
                receipt,
                "2026-05-03",
                null,
                null,
                line("112", "400", "0"),
                customerLine("131", "0", "400", customer, invoice));
        UUID item = itemId(company, INVOICE, invoice);
        UUID tenant = company.tenant();
        String where = " where id = '" + item + "'";

        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, "update acc.open_item set amount = 1" + where))
                .as("mep_app chỉ được đổi số còn mở")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, tenant, "update acc.open_item set open_amount = 1001" + where))
                .as("số còn mở không vượt số gốc")
                .isEqualTo("23514");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, "delete from acc.open_item" + where))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, "delete from acc.clearing"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, "update acc.clearing set amount = 1"))
                .as("mep_app chỉ đổi được trạng thái hủy của lần khớp")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        "update acc.clearing set status = 'CANCELLED', cancel_reason = 'Hủy thử ở database',"
                                + " cancelled_at = now(), cancelled_by = gen_random_uuid();"
                                + " update acc.clearing set status = 'ACTIVE', cancel_reason = null, cancelled_at = null,"
                                + " cancelled_by = null"))
                .as("lần khớp đã hủy không trở lại ACTIVE")
                .isEqualTo("MEP08");
        assertThat(AsTenantUser.sqlState(MepPostgres.OWNER, tenant, "update acc.clearing_line set amount = 1"))
                .isEqualTo("MEP03");
        assertThat(AsTenantUser.sqlState(MepPostgres.OWNER, tenant, "truncate acc.clearing_line"))
                .isEqualTo("MEP03");

        UUID other = TenantFixtures.newTenant();
        for (String table : new String[] {"acc.open_item", "acc.clearing", "acc.clearing_line"}) {
            assertThat(AsTenantUser.count(MepPostgres.APP, other, "select count(*) from " + table))
                    .as("tenant khác không đọc được %s", table)
                    .isZero();
        }
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "with changed as (update acc.open_item set open_amount = 0, status = 'CLEARED'" + where
                                + " returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        other,
                        "insert into acc.clearing (id, tenant_id, kind, account_code, partner_type, partner_id, amount, status,"
                                + " version, created_at, created_by, updated_at, updated_by) values (gen_random_uuid(), '"
                                + tenant + "', 'MANUAL', '131', 'CUSTOMER', '" + customer
                                + "', 1, 'ACTIVE', 0, now(), gen_random_uuid(), now(), gen_random_uuid())"))
                .as("tenant khác không thêm được lần khớp mang tenant_id của tenant này")
                .isEqualTo("42501");
        assertThat(openAmount(company, INVOICE, invoice)).isEqualByComparingTo("600");
    }

    // ---------------------------------------------------------------- công cụ

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        Company company =
                new Company(tenant, TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID()), UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}").with(company.asChief()))
                .andExpect(status().isCreated());
        return company;
    }

    private UUID customer(Company company, String code) throws Exception {
        return partner(company, "/api/customers", code);
    }

    private UUID supplier(Company company, String code) throws Exception {
        return partner(company, "/api/suppliers", code);
    }

    private UUID partner(Company company, String uri, String code) throws Exception {
        MvcResult created = mvc.perform(postJson(
                                uri,
                                "{\"code\":\"" + code + "\",\"name\":\"Công ty " + code + "\",\"paymentTermDays\":30}")
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), PARTNER_MAKER))))
                .andExpect(status().isCreated())
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString())
                .get("id")
                .asString();
        mvc.perform(postJson(uri + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), UUID.randomUUID(), PARTNER_APPROVER))))
                .andExpect(status().isOk());
        return UUID.fromString(id);
    }

    private UUID post(
            Company company,
            String docType,
            UUID docId,
            String date,
            @Nullable LocalDate dueDate,
            @Nullable UUID reversalOf,
            LedgerLine... lines) {
        return inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse(date),
                        LedgerSource.MANUAL,
                        docType,
                        docId,
                        null,
                        null,
                        reversalOf,
                        "Bút toán thử công nợ",
                        List.of(lines),
                        dueDate)));
    }

    private Optional<BusinessException> problem(Company company, LedgerLine... lines) {
        return inTenant(
                company, () -> ledger.problemsOf(company.orgUnit(), LocalDate.parse("2026-05-05"), List.of(lines)));
    }

    private static LedgerLine line(String account, String debit, String credit) {
        return new LedgerLine(account, new BigDecimal(debit), new BigDecimal(credit), null, null, null, null);
    }

    private static LedgerLine customerLine(
            String account, String debit, String credit, UUID customer, @Nullable UUID settlesInvoice) {
        return new LedgerLine(
                account,
                new BigDecimal(debit),
                new BigDecimal(credit),
                null,
                PartnerType.CUSTOMER,
                customer,
                null,
                settlesInvoice == null ? null : new SettledDocument(INVOICE, settlesInvoice));
    }

    private Map<String, Object> item(Company company, String docType, UUID docId) {
        return inTenant(
                company,
                () -> jdbc.sql("select * from acc.open_item where source_doc_type = :t and source_doc_id = :d")
                        .param("t", docType)
                        .param("d", docId)
                        .query()
                        .singleRow());
    }

    private UUID itemId(Company company, String docType, UUID docId) {
        return (UUID) Objects.requireNonNull(item(company, docType, docId).get("id"));
    }

    private BigDecimal openAmount(Company company, String docType, UUID docId) {
        return (BigDecimal) Objects.requireNonNull(item(company, docType, docId).get("open_amount"));
    }

    private long clearings(Company company, String kind) {
        return inTenant(
                company,
                () -> jdbc.sql("select count(*) from acc.clearing where kind = :k")
                        .param("k", kind)
                        .query(Long.class)
                        .single());
    }

    /** Tổng số còn mở theo đối tượng (Nợ trừ Có) bằng số dư sổ cái của đối tượng đó (ADR 0034). */
    private void assertBalancesMatchLedger(Company company, UUID partner) {
        BigDecimal open = inTenant(
                company,
                () -> jdbc.sql("""
                                select coalesce(sum(case side when 'DEBIT' then open_amount else -open_amount end), 0)
                                from acc.open_item where partner_id = :p
                                """).param("p", partner).query(BigDecimal.class).single());
        BigDecimal ledgerBalance = inTenant(
                company,
                () -> jdbc.sql("""
                                select coalesce(sum(debit - credit), 0) from acc.journal_line
                                where partner_id = :p and system_code in ('131', '331')
                                """).param("p", partner).query(BigDecimal.class).single());
        assertThat(open).isEqualByComparingTo(ledgerBalance);
    }

    private org.springframework.test.web.servlet.ResultActions clear(Company company, String body) throws Exception {
        return mvc.perform(postJson("/api/open-item-clearings", body).with(company.asChief()));
    }

    private static String item(UUID openItem, String amount) {
        return "{\"openItemId\":\"" + openItem + "\",\"amount\":\"" + amount + "\"}";
    }

    private static String clearingBody(String note, String... items) {
        return "{\"note\":\"" + note + "\",\"items\":[" + String.join(",", items) + "]}";
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
