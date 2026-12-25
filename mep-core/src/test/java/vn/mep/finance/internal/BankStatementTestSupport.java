package vn.mep.finance.internal;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Doanh nghiệp mẫu, phiếu thu, phiếu chi đã duyệt và các thao tác trên sao kê, dùng chung cho test sao kê ngân hàng. */
@MepWorkerIntegrationTest
abstract class BankStatementTestSupport {

    protected static final String STATEMENTS = "/api/bank-statements";
    protected static final String CASH = "/api/cash-accounts";
    protected static final String RECEIPTS = "/api/receipts";
    protected static final String PAYMENTS = "/api/payments";
    protected static final Instant NOW = Instant.parse("2026-06-01T03:00:00Z");
    protected static final Instant LONG_AGO = Instant.parse("2026-04-01T03:00:00Z");

    protected static final String[] CASH_MANAGER = {
        "finance.cash-account:read", "finance.cash-account:create", "finance.cash-account:update"
    };
    protected static final String[] RECEIPT_MAKER = {"finance.receipt:read", "finance.receipt:create"};
    protected static final String[] RECEIPT_APPROVER = {"finance.receipt:read", "finance.receipt:approve"};
    protected static final String[] PAYMENT_MAKER = {"finance.payment:read", "finance.payment:create"};
    protected static final String[] PAYMENT_APPROVER = {"finance.payment:read", "finance.payment:approve"};
    protected static final String[] BANK_MANAGER = {
        "masterdata.supplier-bank-account:read", "masterdata.supplier-bank-account:update"
    };
    protected static final String[] ACCOUNTANT = {
        "finance.bank-statement:read",
        "finance.bank-statement:create",
        "finance.bank-statement:update",
        "finance.receipt:read",
        "finance.payment:read"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    MutableClock clock;

    protected record Company(
            UUID tenant,
            UUID orgUnit,
            UUID maker,
            UUID approver,
            UUID accountant,
            UUID customer,
            UUID supplier,
            UUID bank,
            UUID otherBank,
            UUID cashBox,
            UUID supplierAccount) {

        RequestPostProcessor asAccountant() {
            return authentication(TestPrincipals.user(tenant, accountant, ACCOUNTANT));
        }

        RequestPostProcessor as(String... permissions) {
            return authentication(TestPrincipals.user(tenant, accountant, permissions));
        }

        RequestPostProcessor asReceiptMaker() {
            return authentication(TestPrincipals.user(tenant, maker, RECEIPT_MAKER));
        }

        RequestPostProcessor asReceiptApprover() {
            return authentication(TestPrincipals.user(tenant, approver, RECEIPT_APPROVER));
        }

        RequestPostProcessor asPaymentMaker() {
            return authentication(TestPrincipals.user(tenant, maker, PAYMENT_MAKER));
        }

        RequestPostProcessor asPaymentApprover() {
            return authentication(TestPrincipals.user(tenant, approver, PAYMENT_APPROVER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    protected long feedCount(Company company, String statementId) {
        return AsTenantUser.count(
                MepPostgres.APP,
                company.tenant(),
                "select count(*) from plt.change_feed where topic = 'fin.bank_statement' and entity_id = '"
                        + statementId + "'");
    }

    protected Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company base = new Company(
                tenant,
                orgUnit,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new UUID(0, 0),
                new UUID(0, 0),
                new UUID(0, 0),
                new UUID(0, 0),
                new UUID(0, 0),
                new UUID(0, 0));
        UUID customer = partner(base, "customers", "KH-S", "0109990011", "customer");
        UUID supplier = partner(base, "suppliers", "NCC-S", "0109990012", "supplier");
        UUID bank = cashAccount(base, "NH-01", "BANK", "112", "BIDV", "1234567890");
        UUID otherBank = cashAccount(base, "NH-02", "BANK", "1121", "VCB", "9876543210");
        UUID cashBox = cashAccount(base, "TM-01", "CASH", "111", null, null);
        clock.setInstant(LONG_AGO);
        String account;
        try {
            account = idOf(mvc.perform(postJson(
                                    "/api/suppliers/" + supplier + "/bank-accounts",
                                    "{\"bankName\":\"Vietcombank\",\"accountNo\":\"0011001234567\","
                                            + "\"accountHolder\":\"CONG TY NCC\"}")
                            .with(authentication(TestPrincipals.user(tenant, base.maker(), BANK_MANAGER))))
                    .andExpect(status().isCreated())
                    .andReturn());
        } finally {
            clock.setInstant(NOW);
        }
        return new Company(
                tenant,
                orgUnit,
                base.maker(),
                base.approver(),
                base.accountant(),
                customer,
                supplier,
                bank,
                otherBank,
                cashBox,
                UUID.fromString(account));
    }

    protected UUID partner(Company company, String path, String code, String taxCode, String kind) throws Exception {
        String id = idOf(mvc.perform(postJson(
                                "/api/" + path,
                                "{\"code\":\"" + code + "\",\"name\":\"Đối tác " + code + "\",\"taxCode\":\"" + taxCode
                                        + "\",\"paymentTermDays\":30}")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "masterdata." + kind + ":create"))))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson("/api/" + path + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "masterdata." + kind + ":approve"))))
                .andExpect(status().isOk());
        return UUID.fromString(id);
    }

    protected UUID cashAccount(Company company, String code, String kind, String ledger, String bank, String number)
            throws Exception {
        String body = "{\"code\":\"" + code + "\",\"name\":\"Quỹ " + code + "\",\"kind\":\"" + kind
                + "\",\"ledgerAccountCode\":\"" + ledger + "\",\"orgUnitId\":\"" + company.orgUnit() + "\""
                + (bank == null ? "" : ",\"bankName\":\"" + bank + "\"")
                + (number == null ? "" : ",\"bankAccountNo\":\"" + number + "\"") + "}";
        return UUID.fromString(idOf(mvc.perform(postJson(CASH, body)
                        .with(authentication(TestPrincipals.user(company.tenant(), company.maker(), CASH_MANAGER))))
                .andExpect(status().isCreated())
                .andReturn()));
    }

    protected static String receiptBody(Company company, UUID cash, String amount) {
        return receiptBody(company, cash, amount, "2026-05-10", "");
    }

    protected static String receiptBody(Company company, UUID cash, String amount, String date, String bankRef) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date + "\",\"bankRef\":\"" + bankRef
                + "\",\"cashAccountId\":\"" + cash
                + "\",\"customerId\":\"" + company.customer() + "\",\"payerName\":\"Nguyễn Văn A\",\"amount\":\""
                + amount + "\",\"description\":\"Thu tiền hàng\",\"lines\":[]}";
    }

    protected String approvedReceipt(Company company, UUID cash, String amount) throws Exception {
        return approvedReceipt(company, receiptBody(company, cash, amount));
    }

    protected String approvedReceipt(Company company, String body) throws Exception {
        String id = idOf(mvc.perform(postJson(RECEIPTS, body).with(company.asReceiptMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(RECEIPTS + "/" + id + "/submit", "{}").with(company.asReceiptMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(RECEIPTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etagOf(RECEIPTS + "/" + id, company.asReceiptApprover()))
                        .with(company.asReceiptApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        return id;
    }

    protected String approvedPayment(Company company, UUID cash, String amount) throws Exception {
        return approvedPayment(company, cash, amount, "2026-05-12");
    }

    protected String approvedPayment(Company company, UUID cash, String amount, String date) throws Exception {
        String body = "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date + "\",\"cashAccountId\":\""
                + cash + "\",\"supplierId\":\"" + company.supplier() + "\",\"payeeName\":\"Trần Văn B\""
                + ",\"supplierBankAccountId\":\"" + company.supplierAccount() + "\",\"amount\":\"" + amount
                + "\",\"description\":\"Trả tiền hàng\",\"lines\":[]}";
        return approvedPayment(company, body);
    }

    protected String approvedPayment(Company company, String body) throws Exception {
        String id = idOf(mvc.perform(postJson(PAYMENTS, body).with(company.asPaymentMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asPaymentMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etagOf(PAYMENTS + "/" + id, company.asPaymentApprover()))
                        .with(company.asPaymentApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        return id;
    }

    protected String etagOf(String uri, RequestPostProcessor user) throws Exception {
        return Objects.requireNonNull(
                mvc.perform(get(uri).with(user)).andReturn().getResponse().getHeader("ETag"));
    }

    protected String lineEtag(Company company, String statementId, String lineId) throws Exception {
        return etagOf(STATEMENTS + "/" + statementId + "/lines/" + lineId, company.asAccountant());
    }

    protected org.springframework.test.web.servlet.ResultActions match(
            Company company, String statementId, String lineId, String docId) throws Exception {
        return mvc.perform(postJson(
                        STATEMENTS + "/" + statementId + "/lines/" + lineId + "/match", "{\"docId\":\"" + docId + "\"}")
                .header("If-Match", lineEtag(company, statementId, lineId))
                .with(company.asAccountant()));
    }

    protected String importStatement(Company company, String body) throws Exception {
        return idOf(mvc.perform(postJson(STATEMENTS, body).with(company.asAccountant()))
                .andExpect(status().isCreated())
                .andReturn());
    }

    protected List<String> lineIds(Company company, String statementId) throws Exception {
        JsonNode items = json.readTree(mvc.perform(get(STATEMENTS + "/" + statementId + "/lines?size=200")
                                .with(company.asAccountant()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("items");
        List<String> ids = new java.util.ArrayList<>();
        items.forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    protected static String statement(UUID cash, String no, String opening, String closing, String... lines) {
        return "{\"cashAccountId\":\"" + cash + "\",\"statementNo\":\"" + no
                + "\",\"periodFrom\":\"2026-05-01\",\"periodTo\":\"2026-05-31\",\"openingBalance\":\"" + opening
                + "\",\"closingBalance\":\"" + closing + "\",\"lines\":[" + String.join(",", lines) + "]}";
    }

    protected static String line(String date, String direction, String amount, String description, String ref) {
        return "{\"txDate\":\"" + date + "\",\"direction\":\"" + direction + "\",\"amount\":\"" + amount
                + "\",\"description\":\"" + description + "\",\"bankRef\":\"" + ref + "\"}";
    }

    protected String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }
}
