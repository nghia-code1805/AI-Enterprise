package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.TenantFixtures;

/**
 * Phạm vi đơn vị của phân hệ tiền (ADR 0074, TK-288): công ty có hai chi nhánh A và B, mỗi chi nhánh một quỹ tiền mặt, một tài khoản ngân
 * hàng. Người của A không thấy, không mở, không ghi được quỹ, phiếu thu, phiếu chi, sao kê, lệnh chuyển tiền của B.
 */
@CoversDocumentScope({"RECEIPT", "PAYMENT"})
class CashScopeIT extends BankStatementTestSupport {

    private static final String ORDERS = "/api/transfer-orders";
    private static final String RANGE = "?from=2026-05-01&to=2026-05-31";
    private static final String[] MONEY = {
        "finance.cash-account:read",
        "finance.cash-account:create",
        "finance.cash-account:update",
        "finance.receipt:read",
        "finance.receipt:create",
        "finance.receipt:approve",
        "finance.payment:read",
        "finance.payment:create",
        "finance.payment:approve",
        "finance.bank-statement:read",
        "finance.bank-statement:create",
        "finance.bank-statement:update",
        "finance.transfer-order:read",
        "finance.transfer-order:create",
        "finance.transfer-order:export",
        "finance.transfer-order:cancel"
    };

    private Company base;
    private Company a;
    private Company b;
    private RequestPostProcessor inA;
    private RequestPostProcessor inB;
    private RequestPostProcessor everywhere;

    @BeforeEach
    void branches() throws Exception {
        base = company();
        a = branch("A");
        b = branch("B");
        inA = user(a.orgUnit());
        inB = user(b.orgUnit());
        everywhere = user(base.orgUnit());
    }

    @Test
    void cashAccountsAreSeenAndKeptByTheirOwnBranch() throws Exception {
        mvc.perform(get(CASH).with(inA)).andExpect(jsonPath("$.items[*].code", containsInAnyOrder("TMA", "NHA")));
        mvc.perform(get(CASH + "?kind=BANK&q=nha").with(everywhere))
                .andExpect(jsonPath("$.items[*].code", containsInAnyOrder("NHA")));
        mvc.perform(get(CASH + "?orgUnitId=" + b.orgUnit()).with(inA))
                .andExpect(jsonPath("$.items.length()").value(0));
        missing(get(CASH + "/" + b.cashBox()));
        missing(get(CASH + "/" + b.cashBox() + "/ledger" + RANGE));
        missing(get(CASH + "/" + b.bank() + "/transfer-layout"));
        missing(get(CASH + "/" + b.bank() + "/statement-layout"));
        forbidden(postJson(
                CASH,
                "{\"code\":\"X\",\"name\":\"X\",\"kind\":\"CASH\",\"ledgerAccountCode\":\"111\",\"orgUnitId\":\""
                        + b.orgUnit() + "\"}"));
        forbidden(put(CASH + "/" + b.cashBox())
                .header("If-Match", "\"0\"")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Đổi tên\",\"status\":\"ACTIVE\"}"));

        // Hai quỹ tiền mặt khai chung tài khoản 111: người ở một chi nhánh không được thấy số gộp của cả hai.
        mvc.perform(get(CASH + "/balances").with(inA))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.cashAccountId == '" + a.cashBox() + "')].balance")
                        .value((Object) null))
                .andExpect(jsonPath("$[?(@.cashAccountId == '" + a.bank() + "')].balance")
                        .value("0"));
        mvc.perform(get(CASH + "/" + a.cashBox() + "/ledger" + RANGE).with(inA)).andExpect(status().isForbidden());
        mvc.perform(get(CASH + "/" + a.bank() + "/ledger" + RANGE).with(inA)).andExpect(status().isOk());
    }

    @Test
    void receiptsOfAnotherBranchAreNeitherSeenNorWritten() throws Exception {
        String own = draft(RECEIPTS, receiptBody(a, a.bank(), "1000000"));
        String other = draft(RECEIPTS, receiptBody(b, b.bank(), "2000000"));

        writesStayInTheBranch(
                RECEIPTS, own, other, receiptBody(a, a.bank(), "3000000"), receiptBody(b, b.bank(), "1000000"));
        // Quyền của kế toán viên cũng theo đơn vị.
        RequestPostProcessor accountant = user(a.orgUnit(), "finance.receipt:read", "finance.bank-receipt:create");
        mvc.perform(postJson(RECEIPTS, receiptBody(b, b.bank(), "1000000")).with(accountant))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(RECEIPTS, receiptBody(a, a.bank(), "1000000")).with(accountant))
                .andExpect(status().isCreated());
    }

    @Test
    void paymentsOfAnotherBranchAreNeitherSeenNorWritten() throws Exception {
        String own = draft(PAYMENTS, payment(a, "1000000"));
        String other = draft(PAYMENTS, payment(b, "2000000"));

        writesStayInTheBranch(PAYMENTS, own, other, payment(a, "3000000"), payment(b, "1000000"));
        // Số thuế phải nộp là số của cả doanh nghiệp.
        forbidden(get(PAYMENTS + "/tax-dues?period=2026-05"));
        forbidden(get(PAYMENTS + "/contributions-due?orgUnitId=" + base.orgUnit() + "&month=2026-05-01"));
    }

    @Test
    void statementsAndTransferOrdersFollowTheBankAccount() throws Exception {
        String own = statementOf(a, inA);
        String other = statementOf(b, inB);
        mvc.perform(get(STATEMENTS).with(inA))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(own));
        missing(get(STATEMENTS + "/" + other));
        missing(get(STATEMENTS + "/" + other + "/lines"));
        forbidden(postJson(STATEMENTS, statement(b.bank(), "SK-9", "0", "0", line("2026-05-02", "IN", "1", "x", "z"))));
        forbidden(postJson(STATEMENTS + "/" + other + "/auto-match", "{}"));
        String line = STATEMENTS + "/" + other + "/lines/"
                + json.readTree(mvc.perform(
                                        get(STATEMENTS + "/" + other + "/lines").with(inB))
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                        .get("items")
                        .get(0)
                        .get("id")
                        .asString();
        missing(get(line));
        forbidden(postJson(line + "/ignore", "{\"reason\":\"Phí ngân hàng tháng năm\"}")
                .header("If-Match", "\"0\""));
        forbidden(postJson(
                "/api/bank-statement-requests",
                "{\"cashAccountId\":\"" + b.bank() + "\",\"periodFrom\":\"2026-05-01\",\"periodTo\":\"2026-05-10\"}"));

        String ownOrder = transferOrder(a);
        String otherOrder = transferOrder(b);
        mvc.perform(get(ORDERS).with(inA))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(ownOrder));
        missing(get(ORDERS + "/" + otherOrder));
        forbidden(get(ORDERS + "/candidates?cashAccountId=" + b.bank()));
        forbidden(postJson(ORDERS + "/" + otherOrder + "/exports", "{}")
                .header("If-Match", etagOf(ORDERS + "/" + otherOrder, inB)));
        forbidden(postJson(ORDERS + "/" + otherOrder + "/cancel", "{\"reason\":\"Lập nhầm lệnh chuyển tiền\"}")
                .header("If-Match", etagOf(ORDERS + "/" + otherOrder, inB)));
    }

    // ---- Công cụ

    private void writesStayInTheBranch(String path, String own, String other, String ofA, String ofB) throws Exception {
        mvc.perform(get(path + RANGE).with(inA))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(own));
        mvc.perform(get(path + RANGE).with(everywhere))
                .andExpect(jsonPath("$.items[*].id", containsInAnyOrder(own, other)));
        missing(get(path + "/" + other));
        missing(get(path + "/" + other + "/history"));
        missing(get(path + "/" + other + "/pdf"));
        forbidden(postJson(path, ofB));
        forbidden(changed(path + "/" + other, ofB, inB));
        forbidden(changed(path + "/" + own, ofB, inA));
        mvc.perform(changed(path + "/" + own, ofA, inA).with(inA)).andExpect(status().isOk());
        forbidden(delete(path + "/" + other).header("If-Match", etagOf(path + "/" + other, inB)));
        forbidden(postJson(path + "/" + other + "/submit", "{}"));
        mvc.perform(postJson(path + "/" + other + "/submit", "{}").with(inB)).andExpect(status().isOk());
        String etag = etagOf(path + "/" + other, everywhere);
        forbidden(postJson(path + "/" + other + "/approve", "{}").header("If-Match", etag));
        forbidden(postJson(path + "/" + other + "/return", "{\"comment\":\"Sai số tiền\"}")
                .header("If-Match", etag));
        mvc.perform(postJson(path + "/" + other + "/approve", "{}")
                        .header("If-Match", etag)
                        .with(everywhere))
                .andExpect(status().isOk());
        forbidden(postJson(path + "/" + other + "/reverse", "{\"reason\":\"Ghi nhầm chi nhánh\"}"));
    }

    private MockHttpServletRequestBuilder changed(String uri, String body, RequestPostProcessor reader)
            throws Exception {
        return put(uri).header("If-Match", etagOf(uri, reader))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private void missing(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request.with(inA)).andExpect(status().isNotFound());
    }

    private void forbidden(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request.with(inA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
    }

    private String draft(String path, String body) throws Exception {
        return idOf(mvc.perform(postJson(path, body).with(user(base.orgUnit())))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private String statementOf(Company branch, RequestPostProcessor user) throws Exception {
        return idOf(mvc.perform(postJson(
                                STATEMENTS,
                                statement(
                                        branch.bank(),
                                        "SK-1",
                                        "0",
                                        "5000",
                                        line("2026-05-02", "IN", "5000", "Lãi tiền gửi", "R1")))
                        .with(user))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private String transferOrder(Company branch) throws Exception {
        String payment = approvedPayment(branch, payment(branch, "1000000"));
        return idOf(mvc.perform(postJson(
                                ORDERS,
                                "{\"cashAccountId\":\"" + branch.bank()
                                        + "\",\"orderDate\":\"2026-05-20\",\"paymentIds\":[\"" + payment + "\"]}")
                        .with(user(branch.orgUnit())))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private static String payment(Company branch, String amount) {
        return "{\"orgUnitId\":\"" + branch.orgUnit() + "\",\"docDate\":\"2026-05-12\",\"cashAccountId\":\""
                + branch.bank() + "\",\"supplierId\":\"" + branch.supplier() + "\",\"payeeName\":\"Trần Văn B\""
                + ",\"supplierBankAccountId\":\"" + branch.supplierAccount() + "\",\"amount\":\"" + amount
                + "\",\"description\":\"Trả tiền hàng\",\"lines\":[]}";
    }

    private Company branch(String name) throws Exception {
        UUID unit = TenantFixtures.newBranch(base.tenant(), base.orgUnit());
        Company empty = with(unit, base.bank(), base.cashBox());
        // Tài khoản ngân hàng của mỗi chi nhánh có số hiệu riêng, quỹ tiền mặt thì chung 111.
        UUID cashBox = cashAccount(empty, "TM" + name, "CASH", "111", null, null);
        UUID bank = cashAccount(empty, "NH" + name, "BANK", "1121" + name, "BIDV", "55" + (int) name.charAt(0));
        assertThat(unit).isNotEqualTo(base.orgUnit());
        return with(unit, bank, cashBox);
    }

    private Company with(UUID unit, UUID bank, UUID cashBox) {
        return new Company(
                base.tenant(),
                unit,
                base.maker(),
                base.approver(),
                base.accountant(),
                base.customer(),
                base.supplier(),
                bank,
                base.otherBank(),
                cashBox,
                base.supplierAccount());
    }

    private RequestPostProcessor user(@Nullable UUID unit) {
        return user(unit, MONEY);
    }

    /** Người mới, các quyền giao ở {@code unit}. */
    private RequestPostProcessor user(@Nullable UUID unit, String... permissions) {
        UUID id = UUID.randomUUID();
        Set<PermissionGrant> grants = Stream.of(permissions)
                .map(permission -> new PermissionGrant(permission, unit))
                .collect(Collectors.toUnmodifiableSet());
        return authentication(
                new MepAuthenticationToken(new CurrentUser(id, base.tenant(), "user-" + id, "user", grants)));
    }
}
