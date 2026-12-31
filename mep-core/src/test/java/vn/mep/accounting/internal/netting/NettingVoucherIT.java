package vn.mep.accounting.internal.netting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.gl.SettledDocument;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chứng từ bù trừ công nợ ACC-NET (ADR 0034, mục 3 và mục 6 của đặc tả) trên PostgreSQL thật: lập, trình, duyệt bởi người khác
 * thì ghi Nợ 331 / Có 131 và khớp {@code NETTING} các khoản đã chọn; chỉ cho cặp đã liên kết; không vượt số còn mở hay số nhỏ
 * hơn giữa phải thu và phải trả; khoản bị khớp chỗ khác giữa lúc trình và lúc duyệt thì duyệt hỏng cả lần; đảo trả công nợ về
 * như trước; cách ly tenant; khóa kỳ chờ chứng từ chưa ghi sổ.
 */
@MepWorkerIntegrationTest
@CoversDocumentScope("NETTING_VOUCHER")
class NettingVoucherIT {

    private static final String BASE = "/api/netting-vouchers";
    private static final String SALE = "TST_SALE_INVOICE";
    private static final String PURCHASE = "TST_PURCHASE_INVOICE";
    private static final String TAX_CODE = "0109990001";

    private static final String[] MAKER = {"accounting.netting:read", "accounting.netting:create"};
    private static final String[] APPROVER = {"accounting.netting:read", "accounting.netting:approve"};
    private static final String[] PARTNER_MAKER = {"masterdata.customer:create", "masterdata.supplier:create"};
    private static final String[] PARTNER_APPROVER = {"masterdata.customer:approve", "masterdata.supplier:approve"};
    private static final String[] LINK_MAKER = {"masterdata.customer-supplier-link:create"};
    private static final String[] LINK_APPROVER = {"masterdata.customer-supplier-link:approve"};

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    @Autowired
    NettingVoucherCloseCheck closeCheck;

    private record Company(UUID tenant, UUID orgUnit, UUID maker, UUID approver) {

        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }

        RequestPostProcessor asApprover() {
            return authentication(TestPrincipals.user(tenant, approver, APPROVER));
        }
    }

    /** Cặp khách hàng – nhà cung cấp cùng mã số thuế, đã liên kết hay chưa. */
    private record Pair(UUID customer, UUID supplier) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-01T03:00:00Z"));
    }

    @Test
    void anApprovedNettingVoucherPostsPayableAgainstReceivableAndClosesTheChosenItems() throws Exception {
        Company company = company();
        Pair pair = linkedPair(company, "2026-01-01");
        UUID sale = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        postSale(company, sale, pair.customer(), "1000000");
        postPurchase(company, purchase, pair.supplier(), "700000");
        UUID receivable = itemId(company, SALE, sale);
        UUID payable = itemId(company, PURCHASE, purchase);

        MvcResult created = mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-10", line(receivable, "700000"), line(payable, "700000")))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.amount").value("700000"))
                .andExpect(jsonPath("$.lines[0].partnerType").value("CUSTOMER"))
                .andExpect(jsonPath("$.lines[0].accountCode").value("131"))
                .andExpect(jsonPath("$.lines[0].openItem.sourceDocId").isNotEmpty())
                .andExpect(jsonPath("$.lines[0].openItem.side").value("DEBIT"))
                .andExpect(jsonPath("$.lines[1].partnerType").value("SUPPLIER"))
                .andExpect(jsonPath("$.lines[1].accountCode").value("331"))
                .andReturn();
        String id = idOf(created);

        mvc.perform(postJson(BASE + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        mvc.perform(postJson(BASE + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), company.maker(), "accounting.netting:approve"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(BASE + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value("BTCN-2026-000001"));

        List<Map<String, Object>> entryLines = entryLines(company, UUID.fromString(id));
        assertThat(entryLines).hasSize(2);
        assertThat(entryLines.get(0)).containsEntry("system_code", "131").containsEntry("partner_id", pair.customer());
        assertThat((BigDecimal) entryLines.get(0).get("credit")).isEqualByComparingTo("700000");
        assertThat(entryLines.get(1)).containsEntry("system_code", "331").containsEntry("partner_id", pair.supplier());
        assertThat((BigDecimal) entryLines.get(1).get("debit")).isEqualByComparingTo("700000");

        assertThat(openAmount(company, receivable)).isEqualByComparingTo("300000");
        assertThat(openAmount(company, payable)).isEqualByComparingTo("0");
        assertThat(clearings(company, "NETTING", "ACTIVE")).isEqualTo(2);
        String where = " where netting_voucher_id = '" + id + "'";
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "update acc.netting_voucher_line set amount = 1" + where))
                .as("dòng của chứng từ đã ghi sổ không sửa được")
                .isEqualTo("MEP02");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "delete from acc.netting_voucher where id = '" + id + "'"))
                .isEqualTo("MEP01");
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from acc.netting_voucher" + " where id = '" + id + "'"))
                .as("tenant khác không thấy chứng từ")
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.netting_voucher_line set amount = 1" + where
                                + " returning 1) select count(*) from changed"))
                .as("tenant khác không sửa được dòng")
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "insert into acc.netting_voucher_line (id, tenant_id, netting_voucher_id, line_no, open_item_id,"
                                + " partner_type, account_code, amount, version, created_at, created_by, updated_at,"
                                + " updated_by) values (gen_random_uuid(), '" + company.tenant() + "', '" + id
                                + "', 9, '"
                                + payable + "', 'SUPPLIER', '331', 1, 0, now(), gen_random_uuid(), now(),"
                                + " gen_random_uuid())"))
                .as("tenant khác không thêm được dòng vào chứng từ")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update acc.clearing set status = 'CANCELLED', cancel_reason = 'Tự hủy bằng SQL',"
                                + " cancelled_at = now(), cancelled_by = gen_random_uuid() where kind = 'NETTING'"))
                .as("lần khớp bù trừ chưa bị đảo thì không hủy được, kể cả bằng SQL")
                .isEqualTo("MEP08");
        assertBalancesMatchLedger(company, pair.customer());
        assertBalancesMatchLedger(company, pair.supplier());

        mvc.perform(postJson(
                                "/api/open-item-clearings/" + nettingClearing(company) + "/cancel",
                                "{\"reason\":\"Hủy thử lần khớp bù trừ\"}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), company.approver(), "accounting.open-item:cancel"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLEARING-INVALID-STATE"));
    }

    /** ADR 0074, TK-287: người của chi nhánh A không thấy, không mở, không ghi được chứng từ bù trừ của chi nhánh B. */
    @Test
    void nettingVouchersStayInTheirBranch() throws Exception {
        Company base = company();
        Pair pair = linkedPair(base, "2026-01-01");
        UUID sale = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        postSale(base, sale, pair.customer(), "900000");
        postPurchase(base, purchase, pair.supplier(), "900000");
        String[] lines = {line(itemId(base, SALE, sale), "100000"), line(itemId(base, PURCHASE, purchase), "100000")};
        Company a = branchOf(base);
        Company b = branchOf(base);
        RequestPostProcessor inA = scoped(a);
        RequestPostProcessor inB = scoped(b);
        String ofA = body(a, pair, "2026-05-10", lines);
        String ofB = body(b, pair, "2026-05-10", lines);
        String own = idOf(mvc.perform(postJson(BASE, ofA).with(inA))
                .andExpect(status().isCreated())
                .andReturn());
        String other = idOf(mvc.perform(postJson(BASE, ofB).with(inB))
                .andExpect(status().isCreated())
                .andReturn());

        String list = BASE + "?from=2026-05-01&to=2026-05-31";
        mvc.perform(get(list).with(inA))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(own));
        mvc.perform(get(list + "&q=bb-01&customerId=" + pair.customer()).with(base.asMaker()))
                .andExpect(jsonPath("$.totalItems").value(2));
        mvc.perform(get(list + "&supplierId=" + UUID.randomUUID()).with(base.asMaker()))
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get(BASE + "/" + other).with(inA)).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/" + other + "/history").with(inA)).andExpect(status().isNotFound());
        mvc.perform(postJson(BASE, ofB).with(inA)).andExpect(status().isForbidden());
        for (String[] change : new String[][] {{other, ofA}, {other, ofB}, {own, ofB}}) {
            mvc.perform(put(BASE + "/" + change[0])
                            .header("If-Match", "\"0\"")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(change[1])
                            .with(inA))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(delete(BASE + "/" + other).header("If-Match", "\"0\"").with(inA))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(BASE + "/" + other + "/submit", "{}").with(inA)).andExpect(status().isForbidden());
        mvc.perform(postJson(BASE + "/" + other + "/submit", "{}").with(inB)).andExpect(status().isOk());
        for (String action : List.of("approve", "return")) {
            mvc.perform(postJson(BASE + "/" + other + "/" + action, "{\"comment\":\"Sai số tiền\"}")
                            .header("If-Match", "\"1\"")
                            .with(inA))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(postJson(BASE + "/" + other + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(scoped(b)))
                .andExpect(status().isOk());
        mvc.perform(postJson(BASE + "/" + other + "/reverse", "{}").with(inA)).andExpect(status().isForbidden());
    }

    private static Company branchOf(Company base) {
        return new Company(
                base.tenant(), TenantFixtures.newBranch(base.tenant(), base.orgUnit()), base.maker(), base.approver());
    }

    /** Người mới, đủ quyền bù trừ, giao ở đơn vị của {@code company}. */
    private static RequestPostProcessor scoped(Company company) {
        return authentication(TestPrincipals.scopedUser(
                company.tenant(),
                UUID.randomUUID(),
                company.orgUnit(),
                "accounting.netting:read",
                "accounting.netting:create",
                "accounting.netting:approve"));
    }

    @Test
    void reversingANettingVoucherReopensTheInvoicesAsBefore() throws Exception {
        Company company = company();
        Pair pair = linkedPair(company, "2026-01-01");
        UUID sale1 = UUID.randomUUID();
        UUID sale2 = UUID.randomUUID();
        UUID purchase1 = UUID.randomUUID();
        UUID purchase2 = UUID.randomUUID();
        postSale(company, sale1, pair.customer(), "300000");
        postSale(company, sale2, pair.customer(), "200000");
        postPurchase(company, purchase1, pair.supplier(), "400000");
        postPurchase(company, purchase2, pair.supplier(), "400000");
        UUID receivable1 = itemId(company, SALE, sale1);
        UUID receivable2 = itemId(company, SALE, sale2);
        UUID payable1 = itemId(company, PURCHASE, purchase1);
        UUID payable2 = itemId(company, PURCHASE, purchase2);
        String id = postedNetting(
                company,
                pair,
                line(receivable1, "300000"),
                line(payable1, "400000"),
                line(receivable2, "200000"),
                line(payable2, "100000"));
        assertThat(openAmount(company, receivable1)).isEqualByComparingTo("0");
        assertThat(openAmount(company, receivable2)).isEqualByComparingTo("0");
        assertThat(openAmount(company, payable1)).isEqualByComparingTo("0");
        assertThat(openAmount(company, payable2)).isEqualByComparingTo("300000");
        assertThat(clearings(company, "NETTING", "ACTIVE")).isEqualTo(4);

        mvc.perform(postJson(BASE + "/" + id + "/reverse", "{\"docDate\":\"2026-05-20\"}")
                        .with(company.asApprover()))
                .andExpect(status().isForbidden());
        MvcResult reversal = mvc.perform(postJson(BASE + "/" + id + "/reverse", "{\"docDate\":\"2026-05-20\"}")
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reversalOfId").value(id))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.amount").value("500000"))
                .andReturn();
        String reversalId = idOf(reversal);
        mvc.perform(put(BASE + "/" + reversalId)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(company, pair, "2026-05-20", line(receivable1, "1")))
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));
        mvc.perform(postJson(BASE + "/" + id + "/reverse", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));

        mvc.perform(postJson(BASE + "/" + reversalId + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk());
        // ADR 0023: duyệt phiếu đảo (ghi đảo chứng từ đã ghi sổ) đòi đăng nhập hai lớp; token chưa qua MFA nhận 401
        // step-up.
        mvc.perform(postJson(BASE + "/" + reversalId + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        mvc.perform(postJson(BASE + "/" + reversalId + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));

        assertThat(openAmount(company, receivable1)).isEqualByComparingTo("300000");
        assertThat(openAmount(company, receivable2)).isEqualByComparingTo("200000");
        assertThat(openAmount(company, payable1)).isEqualByComparingTo("400000");
        assertThat(openAmount(company, payable2)).isEqualByComparingTo("400000");
        assertThat(clearings(company, "NETTING", "ACTIVE")).isZero();
        assertThat(clearings(company, "NETTING", "CANCELLED")).isEqualTo(4);
        assertThat(clearings(company, "REVERSAL", "ACTIVE")).isEqualTo(4);
        assertThat(inTenant(
                        company,
                        () -> jdbc.sql("select count(*) from acc.open_item where status = 'OPEN'"
                                        + " and journal_entry_id in (select id from acc.journal_entry"
                                        + " where source_doc_type = 'NETTING_VOUCHER')")
                                .query(Long.class)
                                .single()))
                .as("khoản của bút toán bù trừ và bút toán đảo khớp hết với nhau")
                .isZero();
        assertBalancesMatchLedger(company, pair.customer());
        assertBalancesMatchLedger(company, pair.supplier());

        mvc.perform(postJson(BASE + "/" + reversalId + "/reverse", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NOT-REVERSIBLE"));
    }

    @Test
    void nettingNeedsALinkedPairAndStaysWithinWhatBothSidesOwe() throws Exception {
        Company company = company();
        Pair unlinked = pair(company, "KH-U", "NCC-U", "0109990002");
        UUID sale = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        postSale(company, sale, unlinked.customer(), "400000");
        postPurchase(company, purchase, unlinked.supplier(), "400000");
        mvc.perform(postJson(
                                BASE,
                                body(
                                        company,
                                        unlinked,
                                        "2026-05-10",
                                        line(itemId(company, SALE, sale), "400000"),
                                        line(itemId(company, PURCHASE, purchase), "400000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NETTING-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("supplierId"));

        Pair pair = linkedPair(company, "2026-05-15");
        UUID sale2 = UUID.randomUUID();
        UUID purchase2 = UUID.randomUUID();
        postSale(company, sale2, pair.customer(), "1000000");
        postPurchase(company, purchase2, pair.supplier(), "700000");
        UUID receivable = itemId(company, SALE, sale2);
        UUID payable = itemId(company, PURCHASE, purchase2);

        // Liên kết hiệu lực từ 15/05: chứng từ ngày 10/05 chưa bù trừ được.
        mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-10", line(receivable, "100000"), line(payable, "100000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NETTING-INVALID"));
        // Vượt số còn mở của khoản phải trả, và hai bên lệch nhau.
        mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-20", line(receivable, "800000"), line(payable, "800000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("lines[1].amount"));
        mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-20", line(receivable, "300000"), line(payable, "200000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("lines"));
        // Khoản phải trả đặt vào chỗ phải thu, khoản lặp, và khoản của tenant khác (không thấy được).
        mvc.perform(postJson(BASE, body(company, pair, "2026-05-20", line(payable, "100000"), line(payable, "100000")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[1].openItemId"));

        // Khách hàng đã trả trước 600.000 (khoản Có 131 không chỉ đích danh): phải thu thuần còn 400.000.
        post(
                company,
                "TST_ADVANCE",
                UUID.randomUUID(),
                "2026-05-16",
                new LedgerLine("112", new BigDecimal("600000"), BigDecimal.ZERO, null, null, null, null),
                new LedgerLine(
                        "131",
                        BigDecimal.ZERO,
                        new BigDecimal("600000"),
                        null,
                        PartnerType.CUSTOMER,
                        pair.customer(),
                        null));
        mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-20", line(receivable, "500000"), line(payable, "500000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("lines"));
        mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-20", line(receivable, "400000"), line(payable, "400000")))
                        .with(company.asMaker()))
                .andExpect(status().isCreated());

        mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-20", line(receivable, "100000"), line(payable, "100000")))
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), company.maker(), "accounting.netting:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void anItemClearedElsewhereBeforeApprovalFailsTheWholeApproval() throws Exception {
        Company company = company();
        Pair pair = linkedPair(company, "2026-01-01");
        UUID sale = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        postSale(company, sale, pair.customer(), "900000");
        postPurchase(company, purchase, pair.supplier(), "600000");
        UUID receivable = itemId(company, SALE, sale);
        UUID payable = itemId(company, PURCHASE, purchase);
        String id = idOf(mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-10", line(receivable, "600000"), line(payable, "600000")))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(BASE + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk());

        // Trả tiền nhà cung cấp, chỉ đích danh hóa đơn mua: khoản phải trả đóng trước khi chứng từ bù trừ được duyệt.
        post(
                company,
                "TST_PAYMENT",
                UUID.randomUUID(),
                "2026-05-12",
                new LedgerLine(
                        "331",
                        new BigDecimal("600000"),
                        BigDecimal.ZERO,
                        null,
                        PartnerType.SUPPLIER,
                        pair.supplier(),
                        null,
                        new SettledDocument(PURCHASE, purchase)),
                new LedgerLine("112", BigDecimal.ZERO, new BigDecimal("600000"), null, null, null, null));
        assertThat(openAmount(company, payable)).isEqualByComparingTo("0");

        mvc.perform(postJson(BASE + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asApprover()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NETTING-INVALID"));
        mvc.perform(get(BASE + "/" + id).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.docNo").doesNotExist());
        assertThat(openAmount(company, receivable)).isEqualByComparingTo("900000");
        assertThat(clearings(company, "NETTING", "ACTIVE")).isZero();
        assertThat(entryLines(company, UUID.fromString(id))).isEmpty();
    }

    @Test
    void aDraftIsEditedReturnedAndDeletedButNeverNetsAnInvoiceIssuedAfterIt() throws Exception {
        Company company = company();
        Pair pair = linkedPair(company, "2026-01-01");
        UUID sale = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        postSale(company, sale, pair.customer(), "900000");
        postPurchase(company, purchase, pair.supplier(), "500000");
        UUID receivable = itemId(company, SALE, sale);
        UUID payable = itemId(company, PURCHASE, purchase);

        // Hóa đơn mua ngày 06/04 không bù trừ được bằng chứng từ ngày 05/04.
        mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-04-05", line(receivable, "100000"), line(payable, "100000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NETTING-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[1].openItemId"));

        MvcResult created = mvc.perform(postJson(
                                BASE,
                                body(company, pair, "2026-05-10", line(receivable, "100000"), line(payable, "100000")))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn();
        String id = idOf(created);
        String etag = Objects.requireNonNull(created.getResponse().getHeader("ETag"));
        MvcResult edited = mvc.perform(put(BASE + "/" + id)
                        .header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(company, pair, "2026-05-11", line(payable, "400000"), line(receivable, "400000")))
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value("400000"))
                .andExpect(jsonPath("$.docDate").value("2026-05-11"))
                .andExpect(jsonPath("$.lines[0].partnerType").value("SUPPLIER"))
                .andExpect(jsonPath("$.lines[1].partnerType").value("CUSTOMER"))
                .andReturn();
        mvc.perform(put(BASE + "/" + id)
                        .header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(company, pair, "2026-05-11", line(receivable, "1"), line(payable, "1")))
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));

        MvcResult submitted = mvc.perform(
                        postJson(BASE + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        String pending = Objects.requireNonNull(submitted.getResponse().getHeader("ETag"));
        assertThat(pending).isNotEqualTo(edited.getResponse().getHeader("ETag"));
        mvc.perform(put(BASE + "/" + id)
                        .header("If-Match", pending)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(company, pair, "2026-05-11", line(receivable, "1"), line(payable, "1")))
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));
        mvc.perform(delete(BASE + "/" + id).header("If-Match", pending).with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));
        mvc.perform(postJson(BASE + "/" + id + "/return", "{}")
                        .header("If-Match", pending)
                        .with(company.asApprover()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        MvcResult returned = mvc.perform(postJson(BASE + "/" + id + "/return", "{\"comment\":\"Thiếu biên bản ký\"}")
                        .header("If-Match", pending)
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        mvc.perform(get(BASE + "/" + id + "/history").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.comment == 'Thiếu biên bản ký')]").exists());

        mvc.perform(delete(BASE + "/" + id)
                        .header(
                                "If-Match",
                                Objects.requireNonNull(returned.getResponse().getHeader("ETag")))
                        .with(company.asMaker()))
                .andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/" + id).with(company.asMaker())).andExpect(status().isNotFound());
        assertThat(openAmount(company, payable)).isEqualByComparingTo("500000");
    }

    /**
     * Hai chứng từ bù trừ cùng chọn trọn một khoản phải trả, duyệt cùng lúc: hai lần ghi sổ xếp hàng ở khóa cây tài khoản và khóa
     * đối tượng, lần sau kiểm lại dưới khóa và bị từ chối cả lần duyệt, khoản không bị khớp vượt số còn mở.
     */
    @Test
    void concurrentApprovalsOfTwoVouchersOnOneItemNeverOverclearIt() throws Exception {
        Company company = company();
        Pair pair = linkedPair(company, "2026-01-01");
        UUID sale = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        postSale(company, sale, pair.customer(), "2000000");
        postPurchase(company, purchase, pair.supplier(), "600000");
        UUID receivable = itemId(company, SALE, sale);
        UUID payable = itemId(company, PURCHASE, purchase);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String id = idOf(mvc.perform(postJson(
                                    BASE,
                                    body(
                                            company,
                                            pair,
                                            "2026-05-10",
                                            line(receivable, "600000"),
                                            line(payable, "600000")))
                            .with(company.asMaker()))
                    .andExpect(status().isCreated())
                    .andReturn());
            mvc.perform(postJson(BASE + "/" + id + "/submit", "{}").with(company.asMaker()))
                    .andExpect(status().isOk());
            ids.add(id);
        }
        RequestPostProcessor approver = company.asApprover();
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> mvc.perform(postJson(BASE + "/" + ids.get(next.getAndIncrement()) + "/approve", "{}")
                                .header("If-Match", "\"1\"")
                                .with(approver))
                        .andReturn()
                        .getResponse());

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsExactlyInAnyOrder(200, 422);
        assertThat(openAmount(company, payable)).isEqualByComparingTo("0");
        assertThat(openAmount(company, receivable)).isEqualByComparingTo("1400000");
        assertThat(clearings(company, "NETTING", "ACTIVE")).isEqualTo(2);
        assertBalancesMatchLedger(company, pair.customer());
        assertBalancesMatchLedger(company, pair.supplier());
    }

    @Test
    void otherTenantsCannotSeeTheVoucherAndUnpostedVouchersHoldThePeriodOpen() throws Exception {
        Company company = company();
        Pair pair = linkedPair(company, "2026-01-01");
        UUID sale = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        postSale(company, sale, pair.customer(), "200000");
        postPurchase(company, purchase, pair.supplier(), "200000");
        String id = idOf(mvc.perform(postJson(
                                BASE,
                                body(
                                        company,
                                        pair,
                                        "2026-05-10",
                                        line(itemId(company, SALE, sale), "200000"),
                                        line(itemId(company, PURCHASE, purchase), "200000")))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        Company other = company();
        mvc.perform(get(BASE + "/" + id).with(other.asMaker())).andExpect(status().isNotFound());
        mvc.perform(get(BASE)
                        .param("from", "2026-05-01")
                        .param("to", "2026-05-31")
                        .with(other.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(BASE)
                        .param("from", "2026-05-01")
                        .param("to", "2026-05-31")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id));

        assertThat(inTenant(
                        company,
                        () -> closeCheck.pendingWork(LocalDate.parse("2026-05-01"), LocalDate.parse("2026-05-31"))))
                .hasValueSatisfying(message -> assertThat(message).contains("1 chứng từ bù trừ"));
        assertThat(inTenant(
                        other,
                        () -> closeCheck.pendingWork(LocalDate.parse("2026-05-01"), LocalDate.parse("2026-05-31"))))
                .isEmpty();
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        Company company = new Company(
                tenant, TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID()), UUID.randomUUID(), UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}")
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "accounting.period:create"))))
                .andExpect(status().isCreated());
        return company;
    }

    private Pair linkedPair(Company company, String effectiveFrom) throws Exception {
        Pair pair = pair(company, "KH-N", "NCC-N", TAX_CODE);
        UUID maker = UUID.randomUUID();
        String link = idOf(mvc.perform(postJson(
                                "/api/customer-supplier-links",
                                "{\"customerId\":\"" + pair.customer() + "\",\"supplierId\":\"" + pair.supplier()
                                        + "\",\"effectiveFrom\":\"" + effectiveFrom + "\"}")
                        .with(authentication(TestPrincipals.user(company.tenant(), maker, LINK_MAKER))))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson("/api/customer-supplier-links/" + link + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), LINK_APPROVER))))
                .andExpect(status().isOk());
        return pair;
    }

    private Pair pair(Company company, String customerCode, String supplierCode, String taxCode) throws Exception {
        return new Pair(
                partner(company, "/api/customers", customerCode, taxCode),
                partner(company, "/api/suppliers", supplierCode, taxCode));
    }

    private UUID partner(Company company, String uri, String code, String taxCode) throws Exception {
        String id = idOf(mvc.perform(postJson(
                                uri,
                                "{\"code\":\"" + code + "\",\"name\":\"Công ty " + code + "\",\"taxCode\":\"" + taxCode
                                        + "\",\"paymentTermDays\":30}")
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), PARTNER_MAKER))))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(uri + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), UUID.randomUUID(), PARTNER_APPROVER))))
                .andExpect(status().isOk());
        return UUID.fromString(id);
    }

    private String postedNetting(Company company, Pair pair, String... lines) throws Exception {
        String id = idOf(mvc.perform(
                        postJson(BASE, body(company, pair, "2026-05-10", lines)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(BASE + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(BASE + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        return id;
    }

    private void postSale(Company company, UUID docId, UUID customer, String amount) {
        post(
                company,
                SALE,
                docId,
                "2026-04-05",
                new LedgerLine(
                        "131", new BigDecimal(amount), BigDecimal.ZERO, null, PartnerType.CUSTOMER, customer, null),
                new LedgerLine("511", BigDecimal.ZERO, new BigDecimal(amount), null, null, null, null));
    }

    private void postPurchase(Company company, UUID docId, UUID supplier, String amount) {
        post(
                company,
                PURCHASE,
                docId,
                "2026-04-06",
                new LedgerLine("152", new BigDecimal(amount), BigDecimal.ZERO, null, null, null, null),
                new LedgerLine(
                        "331", BigDecimal.ZERO, new BigDecimal(amount), null, PartnerType.SUPPLIER, supplier, null));
    }

    private void post(Company company, String docType, UUID docId, String date, LedgerLine... lines) {
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse(date),
                        LedgerSource.MANUAL,
                        docType,
                        docId,
                        null,
                        null,
                        null,
                        "Bút toán thử bù trừ",
                        List.of(lines))));
    }

    private static String body(Company company, Pair pair, String docDate, String... lines) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + docDate + "\",\"customerId\":\""
                + pair.customer() + "\",\"supplierId\":\"" + pair.supplier()
                + "\",\"minutesNo\":\"BB-01\",\"minutesDate\":\"2026-04-01\",\"description\":\"Bù trừ công nợ\","
                + "\"lines\":[" + String.join(",", lines) + "]}";
    }

    private static String line(UUID openItem, String amount) {
        return "{\"openItemId\":\"" + openItem + "\",\"amount\":\"" + amount + "\"}";
    }

    private String idOf(MvcResult result) throws Exception {
        JsonNode node = json.readTree(result.getResponse().getContentAsString());
        return node.get("id").asString();
    }

    private UUID itemId(Company company, String docType, UUID docId) {
        return inTenant(
                company,
                () -> jdbc.sql("select id from acc.open_item where source_doc_type = :t and source_doc_id = :d")
                        .param("t", docType)
                        .param("d", docId)
                        .query(UUID.class)
                        .single());
    }

    private BigDecimal openAmount(Company company, UUID item) {
        return inTenant(
                company,
                () -> jdbc.sql("select open_amount from acc.open_item where id = :id")
                        .param("id", item)
                        .query(BigDecimal.class)
                        .single());
    }

    private long clearings(Company company, String kind, String status) {
        return inTenant(
                company,
                () -> jdbc.sql("select count(*) from acc.clearing where kind = :k and status = :s")
                        .param("k", kind)
                        .param("s", status)
                        .query(Long.class)
                        .single());
    }

    private UUID nettingClearing(Company company) {
        return inTenant(
                company,
                () -> jdbc.sql("select id from acc.clearing where kind = 'NETTING' order by id limit 1")
                        .query(UUID.class)
                        .single());
    }

    private List<Map<String, Object>> entryLines(Company company, UUID voucher) {
        return inTenant(company, () -> jdbc.sql("""
                                select jl.system_code, jl.partner_id, jl.debit, jl.credit
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where je.source_doc_type = 'NETTING_VOUCHER' and je.source_doc_id = :v
                                  and je.reversal_of_id is null
                                order by jl.line_no
                                """).param("v", voucher).query().listOfRows());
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

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
