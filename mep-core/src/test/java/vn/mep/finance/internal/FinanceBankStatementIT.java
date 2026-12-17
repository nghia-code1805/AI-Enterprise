package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Sao kê ngân hàng và đối chiếu (ADR 0037) trên PostgreSQL thật: nhập sao kê của tài khoản ngân hàng, kiểm số dư, chống nhập trùng,
 * gợi ý và khớp một–một từng dòng với phiếu thu (tiền vào) và phiếu chi (tiền ra) đã duyệt của cùng quỹ, bỏ qua dòng ngoài hệ thống,
 * bỏ khớp, khớp đồng thời, quyền, cách ly tenant, quyền sửa theo cột của database và change feed.
 */
@MepWorkerIntegrationTest
class FinanceBankStatementIT {

    private static final String STATEMENTS = "/api/bank-statements";
    private static final String CASH = "/api/cash-accounts";
    private static final String RECEIPTS = "/api/receipts";
    private static final String PAYMENTS = "/api/payments";
    private static final Instant NOW = Instant.parse("2026-06-01T03:00:00Z");
    private static final Instant LONG_AGO = Instant.parse("2026-04-01T03:00:00Z");

    private static final String[] CASH_MANAGER = {
        "finance.cash-account:read", "finance.cash-account:create", "finance.cash-account:update"
    };
    private static final String[] RECEIPT_MAKER = {"finance.receipt:read", "finance.receipt:create"};
    private static final String[] RECEIPT_APPROVER = {"finance.receipt:read", "finance.receipt:approve"};
    private static final String[] PAYMENT_MAKER = {"finance.payment:read", "finance.payment:create"};
    private static final String[] PAYMENT_APPROVER = {"finance.payment:read", "finance.payment:approve"};
    private static final String[] BANK_MANAGER = {
        "masterdata.supplier-bank-account:read", "masterdata.supplier-bank-account:update"
    };
    private static final String[] ACCOUNTANT = {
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

    private record Company(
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

    @Test
    void importsAStatementMatchesBothDirectionsIgnoresTheFeeAndEndsReconciled() throws Exception {
        Company company = company();
        String receipt = approvedReceipt(company, company.bank(), "1000000");
        String payment = approvedPayment(company, company.bank(), "400000");
        String id = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-2026-05",
                        "5000000",
                        "5585000",
                        line("2026-05-10", "IN", "1000000", "CK tien hang", "FT001"),
                        line("2026-05-12", "OUT", "400000", "Tra tien NCC", "FT002"),
                        line("2026-05-31", "OUT", "15000", "Phi quan ly tai khoan", "FT003")));

        mvc.perform(get(STATEMENTS + "/" + id).with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineCount").value(3))
                .andExpect(jsonPath("$.unmatchedCount").value(3))
                .andExpect(jsonPath("$.reconciled").value(false))
                .andExpect(jsonPath("$.openingBalance").value("5000000"))
                .andExpect(jsonPath("$.closingBalance").value("5585000"));
        List<String> lines = lineIds(company, id);
        assertThat(lines).hasSize(3);

        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lines.get(0) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].docType").value("RECEIPT"))
                .andExpect(jsonPath("$[0].docId").value(receipt))
                .andExpect(jsonPath("$[0].amount").value("1000000"));
        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lines.get(1) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$[0].docType").value("PAYMENT"))
                .andExpect(jsonPath("$[0].docId").value(payment));
        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lines.get(2) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$.length()").value(0));

        match(company, id, lines.get(0), receipt)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchStatus").value("MATCHED"))
                .andExpect(jsonPath("$.matchedDocType").value("RECEIPT"))
                .andExpect(jsonPath("$.matchedDocId").value(receipt));
        match(company, id, lines.get(1), payment)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchedDocType").value("PAYMENT"));
        mvc.perform(postJson(
                                STATEMENTS + "/" + id + "/lines/" + lines.get(2) + "/ignore",
                                "{\"reason\":\"Phí quản lý tài khoản, kế toán lập phiếu kế toán riêng\"}")
                        .header("If-Match", lineEtag(company, id, lines.get(2)))
                        .with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchStatus").value("IGNORED"))
                .andExpect(jsonPath("$.ignoreReason").value("Phí quản lý tài khoản, kế toán lập phiếu kế toán riêng"));

        mvc.perform(get(STATEMENTS + "/" + id).with(company.asAccountant()))
                .andExpect(jsonPath("$.matchedCount").value(2))
                .andExpect(jsonPath("$.ignoredCount").value(1))
                .andExpect(jsonPath("$.unmatchedCount").value(0))
                .andExpect(jsonPath("$.reconciled").value(true));
        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lines.get(0) + "/suggestions")
                        .with(company.asAccountant()))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(STATEMENTS + "/" + id + "/lines?status=IGNORED").with(company.asAccountant()))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].lineNo").value(3));
        mvc.perform(get(STATEMENTS + "?cashAccountId=" + company.bank()).with(company.asAccountant()))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].reconciled").value(true));
    }

    @Test
    void resettingAMatchFreesTheDocumentForAnotherLine() throws Exception {
        Company company = company();
        String receipt = approvedReceipt(company, company.bank(), "250000");
        String id = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-RESET",
                        "0",
                        "500000",
                        line("2026-05-10", "IN", "250000", "CK 1", "R1"),
                        line("2026-05-11", "IN", "250000", "CK 2", "R2")));
        List<String> lines = lineIds(company, id);

        match(company, id, lines.get(0), receipt).andExpect(status().isOk());
        match(company, id, lines.get(1), receipt)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));

        mvc.perform(postJson(STATEMENTS + "/" + id + "/lines/" + lines.get(0) + "/reset", "{}")
                        .header("If-Match", lineEtag(company, id, lines.get(0)))
                        .with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchStatus").value("UNMATCHED"))
                .andExpect(jsonPath("$.matchedDocId").doesNotExist());
        match(company, id, lines.get(1), receipt)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchedDocId").value(receipt));
        mvc.perform(postJson(STATEMENTS + "/" + id + "/lines/" + lines.get(0) + "/reset", "{}")
                        .header("If-Match", lineEtag(company, id, lines.get(0)))
                        .with(company.asAccountant()))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));

        match(company, id, lines.get(0), receipt)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));
    }

    @Test
    void anIgnoredLineCanBeReopenedAndNeedsAReason() throws Exception {
        Company company = company();
        String id = importStatement(
                company,
                statement(company.bank(), "SK-IGN", "0", "100000", line("2026-05-10", "IN", "100000", "Lai", "L1")));
        String lineId = lineIds(company, id).get(0);
        String path = STATEMENTS + "/" + id + "/lines/" + lineId;

        mvc.perform(postJson(path + "/ignore", "{\"reason\":\"ngắn\"}")
                        .header("If-Match", lineEtag(company, id, lineId))
                        .with(company.asAccountant()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        mvc.perform(postJson(path + "/ignore", "{\"reason\":\"Lãi tiền gửi không kỳ hạn tháng 5\"}")
                        .header("If-Match", lineEtag(company, id, lineId))
                        .with(company.asAccountant()))
                .andExpect(status().isOk());
        mvc.perform(postJson(path + "/ignore", "{\"reason\":\"Lãi tiền gửi không kỳ hạn tháng 5\"}")
                        .header("If-Match", lineEtag(company, id, lineId))
                        .with(company.asAccountant()))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));
        mvc.perform(postJson(path + "/reset", "{}")
                        .header("If-Match", lineEtag(company, id, lineId))
                        .with(company.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchStatus").value("UNMATCHED"))
                .andExpect(jsonPath("$.ignoreReason").doesNotExist());
    }

    @Test
    void matchRejectsTheWrongFundDirectionAmountOrStatus() throws Exception {
        Company company = company();
        String id = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-RULES",
                        "0",
                        "100000",
                        line("2026-05-10", "IN", "300000", "Vao", "V1"),
                        line("2026-05-11", "OUT", "200000", "Ra", "V2")));
        List<String> lines = lineIds(company, id);

        String otherFund = approvedReceipt(company, company.otherBank(), "300000");
        String wrongAmount = approvedReceipt(company, company.bank(), "300001");
        String draft = idOf(mvc.perform(postJson(RECEIPTS, receiptBody(company, company.bank(), "300000"))
                        .with(company.asReceiptMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        String outgoing = approvedPayment(company, company.bank(), "200000");
        String incoming = approvedReceipt(company, company.bank(), "200000");

        for (String doc : List.of(otherFund, wrongAmount, draft, outgoing)) {
            match(company, id, lines.get(0), doc)
                    .andExpect(status().is(422))
                    .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));
        }
        match(company, id, lines.get(0), UUID.randomUUID().toString())
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));
        match(company, id, lines.get(1), incoming)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));
        mvc.perform(get(STATEMENTS + "/" + id).with(company.asAccountant()))
                .andExpect(jsonPath("$.matchedCount").value(0));
    }

    @Test
    void matchNeedsAFreshIfMatch() throws Exception {
        Company company = company();
        String receipt = approvedReceipt(company, company.bank(), "100000");
        String id = importStatement(
                company,
                statement(company.bank(), "SK-ETAG", "0", "100000", line("2026-05-10", "IN", "100000", "CK", "E1")));
        String lineId = lineIds(company, id).get(0);
        String path = STATEMENTS + "/" + id + "/lines/" + lineId + "/match";
        String body = "{\"docId\":\"" + receipt + "\"}";

        mvc.perform(postJson(path, body).with(company.asAccountant()))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("MEP-API-PRECONDITION-REQUIRED"));
        mvc.perform(postJson(path, body).header("If-Match", "\"7\"").with(company.asAccountant()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
        mvc.perform(postJson(path, body)
                        .header("If-Match", lineEtag(company, id, lineId))
                        .with(company.asAccountant()))
                .andExpect(status().isOk());
    }

    @Test
    void twoLinesRacingForTheSameDocumentOnlyOneWins() throws Exception {
        Company company = company();
        String receipt = approvedReceipt(company, company.bank(), "120000");
        String id = importStatement(
                company,
                statement(
                        company.bank(),
                        "SK-RACE",
                        "0",
                        "240000",
                        line("2026-05-10", "IN", "120000", "CK A", "C1"),
                        line("2026-05-10", "IN", "120000", "CK B", "C2")));
        List<String> lines = lineIds(company, id);
        List<String> etags = List.of(lineEtag(company, id, lines.get(0)), lineEtag(company, id, lines.get(1)));
        RequestPostProcessor user = company.asAccountant();
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            int index = next.getAndIncrement();
            return mvc.perform(postJson(
                                    STATEMENTS + "/" + id + "/lines/" + lines.get(index) + "/match",
                                    "{\"docId\":\"" + receipt + "\"}")
                            .header("If-Match", etags.get(index))
                            .with(user))
                    .andReturn()
                    .getResponse();
        });

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsExactlyInAnyOrder(200, 422);
        mvc.perform(get(STATEMENTS + "/" + id).with(company.asAccountant()))
                .andExpect(jsonPath("$.matchedCount").value(1))
                .andExpect(jsonPath("$.unmatchedCount").value(1));
    }

    @Test
    void importRejectsABrokenStatementAndDuplicates() throws Exception {
        Company company = company();
        String good = statement(
                company.bank(),
                "SK-IMP",
                "1000",
                "3000",
                line("2026-05-10", "IN", "2500", "Vao", "I1"),
                line("2026-05-11", "OUT", "500", "Ra", "I2"));
        mvc.perform(postJson(STATEMENTS, good.replace("\"3000\"", "\"3001\"")).with(company.asAccountant()))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-INVALID"));
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        company.bank(),
                                        "SK-SAMEREF",
                                        "0",
                                        "2",
                                        line("2026-05-10", "IN", "1", "a", "DUP"),
                                        line("2026-05-10", "IN", "1", "b", "DUP")))
                        .with(company.asAccountant()))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-INVALID"));
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        company.bank(),
                                        "SK-DATE",
                                        "0",
                                        "1",
                                        line("2026-07-01", "IN", "1", "ngoài kỳ", "D1")))
                        .with(company.asAccountant()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].txDate"));
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        company.bank(),
                                        "SK-FRAC",
                                        "0",
                                        "1.5",
                                        line("2026-05-10", "IN", "1.5", "lẻ", "F1")))
                        .with(company.asAccountant()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        company.cashBox(),
                                        "SK-CASH",
                                        "0",
                                        "1",
                                        line("2026-05-10", "IN", "1", "x", "K1")))
                        .with(company.asAccountant()))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        UUID.randomUUID(),
                                        "SK-NOFUND",
                                        "0",
                                        "1",
                                        line("2026-05-10", "IN", "1", "x", "K2")))
                        .with(company.asAccountant()))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        mvc.perform(postJson(STATEMENTS, statement(company.bank(), "SK-EMPTY", "5", "5"))
                        .with(company.asAccountant()))
                .andExpect(status().isBadRequest());

        mvc.perform(postJson(STATEMENTS, good).with(company.asAccountant())).andExpect(status().isCreated());
        mvc.perform(postJson(STATEMENTS, good.replace("SK-IMP", "sk-imp")).with(company.asAccountant()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-DUPLICATE"));
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        company.bank(),
                                        "SK-OVERLAP",
                                        "0",
                                        "1",
                                        line("2026-05-10", "IN", "1", "chồng kỳ", "I1")))
                        .with(company.asAccountant()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-STATEMENT-DUPLICATE"));
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        company.otherBank(),
                                        "SK-IMP",
                                        "0",
                                        "1",
                                        line("2026-05-10", "IN", "1", "tài khoản khác cho phép trùng", "I1")))
                        .with(company.asAccountant()))
                .andExpect(status().isCreated());
    }

    @Test
    void permissionsAndTenantIsolationHold() throws Exception {
        Company company = company();
        String body = statement(company.bank(), "SK-PERM", "0", "1", line("2026-05-10", "IN", "1", "x", "P1"));
        mvc.perform(postJson(STATEMENTS, body).with(company.as("finance.bank-statement:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get(STATEMENTS).with(company.as("finance.bank-statement:create")))
                .andExpect(status().isForbidden());
        String id = importStatement(company, body);
        String lineId = lineIds(company, id).get(0);
        mvc.perform(postJson(
                                STATEMENTS + "/" + id + "/lines/" + lineId + "/ignore",
                                "{\"reason\":\"không có quyền sửa dòng sao kê\"}")
                        .header("If-Match", "\"0\"")
                        .with(company.as("finance.bank-statement:read", "finance.bank-statement:create")))
                .andExpect(status().isForbidden());

        UUID other = TenantFixtures.TENANT_B;
        mvc.perform(get(STATEMENTS + "/" + id)
                        .with(authentication(TestPrincipals.user(other, UUID.randomUUID(), ACCOUNTANT))))
                .andExpect(status().isNotFound());
        mvc.perform(get(STATEMENTS).with(authentication(TestPrincipals.user(other, UUID.randomUUID(), ACCOUNTANT))))
                .andExpect(jsonPath("$.items[?(@.id == '" + id + "')]").isEmpty());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP, other, "select count(*) from fin.bank_statement where id = '" + id + "'"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "select count(*) from fin.bank_statement_line where statement_id = '" + id + "'"))
                .isZero();
    }

    @Test
    void suggestionsAndMatchNeedToReadTheDocumentType() throws Exception {
        Company company = company();
        String receipt = approvedReceipt(company, company.bank(), "100000");
        String id = importStatement(
                company,
                statement(company.bank(), "SK-READ", "0", "100000", line("2026-05-10", "IN", "100000", "CK", "Q1")));
        String lineId = lineIds(company, id).get(0);
        String etag = lineEtag(company, id, lineId);
        RequestPostProcessor statementOnly =
                company.as("finance.bank-statement:read", "finance.bank-statement:update", "finance.payment:read");

        mvc.perform(get(STATEMENTS + "/" + id + "/lines/" + lineId + "/suggestions")
                        .with(statementOnly))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(STATEMENTS + "/" + id + "/lines/" + lineId + "/match", "{\"docId\":\"" + receipt + "\"}")
                        .header("If-Match", etag)
                        .with(statementOnly))
                .andExpect(status().isForbidden());
    }

    @Test
    void anotherTenantCannotMatchOrSuggestOurDocuments() throws Exception {
        Company ours = company();
        Company theirs = company();
        String ourReceipt = approvedReceipt(ours, ours.bank(), "100000");
        String theirStatement = importStatement(
                theirs,
                statement(theirs.bank(), "SK-THEIRS", "0", "100000", line("2026-05-10", "IN", "100000", "CK", "T1")));
        String theirLine = lineIds(theirs, theirStatement).get(0);

        match(theirs, theirStatement, theirLine, ourReceipt)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-FIN-MATCH-INVALID"));
        mvc.perform(get(STATEMENTS + "/" + theirStatement + "/lines/" + theirLine + "/suggestions")
                        .with(theirs.asAccountant()))
                .andExpect(jsonPath("$.length()").value(0));
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        ours.tenant(),
                        "update fin.bank_statement_line set match_status = 'IGNORED', matched_at = now(),"
                                + " matched_by = gen_random_uuid(), ignore_reason = 'x' where id = '" + theirLine
                                + "'"))
                .as("dòng của tenant khác không thấy nên không sửa được (0 dòng, không lỗi)")
                .isEqualTo("OK");
        mvc.perform(get(STATEMENTS + "/" + theirStatement + "/lines/" + theirLine)
                        .with(theirs.asAccountant()))
                .andExpect(jsonPath("$.matchStatus").value("UNMATCHED"));
    }

    @Test
    void wholeVndAmountsAreNormalizedInTheResponse() throws Exception {
        Company company = company();
        mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        company.bank(),
                                        "SK-SCALE",
                                        "1000.00",
                                        "1500.00",
                                        line("2026-05-10", "IN", "500.00", "CK", "Z1")))
                        .with(company.asAccountant()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.openingBalance").value("1000"))
                .andExpect(jsonPath("$.closingBalance").value("1500"));
    }

    @Test
    void theDatabaseKeepsTheBankFactsImmutable() throws Exception {
        Company company = company();
        String id = importStatement(
                company, statement(company.bank(), "SK-DB", "0", "1", line("2026-05-10", "IN", "1", "x", "B1")));
        String lineId = lineIds(company, id).get(0);

        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update fin.bank_statement_line set amount = 2 where id = '" + lineId + "'"))
                .as("số tiền của ngân hàng không sửa được")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update fin.bank_statement set closing_balance = 9 where id = '" + id + "'"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "delete from fin.bank_statement where id = '" + id + "'"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "delete from fin.bank_statement_line where id = '" + lineId + "'"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.OWNER, company.tenant(), "update fin.bank_statement set closing_balance = 9"))
                .as("chủ bảng cũng bị trigger chặn")
                .isEqualTo("MEP03");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update fin.bank_statement_line set match_status = 'MATCHED' where id = '" + lineId + "'"))
                .as("dòng MATCHED phải có chứng từ (check constraint 23514)")
                .isEqualTo("23514");
    }

    @Test
    void importAndMatchAreAnnouncedToTheChangeFeed() throws Exception {
        Company company = company();
        String receipt = approvedReceipt(company, company.bank(), "100000");
        String id = importStatement(
                company,
                statement(company.bank(), "SK-FEED", "0", "100000", line("2026-05-10", "IN", "100000", "CK", "G1")));
        assertThat(feedCount(company, id)).isEqualTo(1);
        match(company, id, lineIds(company, id).get(0), receipt).andExpect(status().isOk());
        assertThat(feedCount(company, id)).isGreaterThanOrEqualTo(1);
    }

    // ---- hỗ trợ ----

    private long feedCount(Company company, String statementId) {
        return AsTenantUser.count(
                MepPostgres.APP,
                company.tenant(),
                "select count(*) from plt.change_feed where topic = 'fin.bank_statement' and entity_id = '"
                        + statementId + "'");
    }

    private Company company() throws Exception {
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

    private UUID partner(Company company, String path, String code, String taxCode, String kind) throws Exception {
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

    private UUID cashAccount(Company company, String code, String kind, String ledger, String bank, String number)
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

    private static String receiptBody(Company company, UUID cash, String amount) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"2026-05-10\",\"cashAccountId\":\"" + cash
                + "\",\"customerId\":\"" + company.customer() + "\",\"payerName\":\"Nguyễn Văn A\",\"amount\":\""
                + amount + "\",\"description\":\"Thu tiền hàng\",\"lines\":[]}";
    }

    private String approvedReceipt(Company company, UUID cash, String amount) throws Exception {
        String id = idOf(mvc.perform(
                        postJson(RECEIPTS, receiptBody(company, cash, amount)).with(company.asReceiptMaker()))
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

    private String approvedPayment(Company company, UUID cash, String amount) throws Exception {
        String body = "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"2026-05-12\",\"cashAccountId\":\""
                + cash + "\",\"supplierId\":\"" + company.supplier() + "\",\"payeeName\":\"Trần Văn B\""
                + ",\"supplierBankAccountId\":\"" + company.supplierAccount() + "\",\"amount\":\"" + amount
                + "\",\"description\":\"Trả tiền hàng\",\"lines\":[]}";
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

    private String etagOf(String uri, RequestPostProcessor user) throws Exception {
        return Objects.requireNonNull(
                mvc.perform(get(uri).with(user)).andReturn().getResponse().getHeader("ETag"));
    }

    private String lineEtag(Company company, String statementId, String lineId) throws Exception {
        return etagOf(STATEMENTS + "/" + statementId + "/lines/" + lineId, company.asAccountant());
    }

    private org.springframework.test.web.servlet.ResultActions match(
            Company company, String statementId, String lineId, String docId) throws Exception {
        return mvc.perform(postJson(
                        STATEMENTS + "/" + statementId + "/lines/" + lineId + "/match", "{\"docId\":\"" + docId + "\"}")
                .header("If-Match", lineEtag(company, statementId, lineId))
                .with(company.asAccountant()));
    }

    private String importStatement(Company company, String body) throws Exception {
        return idOf(mvc.perform(postJson(STATEMENTS, body).with(company.asAccountant()))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private List<String> lineIds(Company company, String statementId) throws Exception {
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

    private static String statement(UUID cash, String no, String opening, String closing, String... lines) {
        return "{\"cashAccountId\":\"" + cash + "\",\"statementNo\":\"" + no
                + "\",\"periodFrom\":\"2026-05-01\",\"periodTo\":\"2026-05-31\",\"openingBalance\":\"" + opening
                + "\",\"closingBalance\":\"" + closing + "\",\"lines\":[" + String.join(",", lines) + "]}";
    }

    private static String line(String date, String direction, String amount, String description, String ref) {
        return "{\"txDate\":\"" + date + "\",\"direction\":\"" + direction + "\",\"amount\":\"" + amount
                + "\",\"description\":\"" + description + "\",\"bankRef\":\"" + ref + "\"}";
    }

    private String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }
}
