package vn.mep.accounting.internal.disposal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Doanh nghiệp, thẻ tài sản, thẻ 242 và các lệnh REST dùng chung cho test ghi giảm và test đảo chứng từ sinh thẻ. */
abstract class AssetCardTestSupport {

    static final String DISPOSALS = "/api/asset-disposals";
    static final String DEPRECIATIONS = "/api/depreciation-runs";
    static final String ALLOCATIONS = "/api/allocation-runs";
    static final String INVALID = "MEP-ACC-ASSET-DISPOSAL-INVALID";
    static final String STALE = "MEP-ACC-ASSET-DISPOSAL-STALE";

    static final String[] MAKER = Stream.of(
                    "asset-acquisition",
                    "depreciation",
                    "expense-recognition",
                    "allocation",
                    "asset-disposal",
                    "fixed-asset",
                    "deferred-expense")
            .flatMap(feature -> Stream.of("read", "create", "update").map(a -> "accounting." + feature + ":" + a))
            .toArray(String[]::new);
    static final String[] APPROVER = Stream.of(
                    "asset-acquisition", "depreciation", "expense-recognition", "allocation", "asset-disposal")
            .flatMap(feature -> Stream.of("read", "approve").map(a -> "accounting." + feature + ":" + a))
            .toArray(String[]::new);

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    @Autowired
    AssetDisposalCloseCheck closeCheck;

    record Company(UUID tenant, UUID unit, UUID supplier, UUID maker, UUID approver) {}

    record Reply(int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString();
        }

        String errors() {
            return body.path("errors").toString();
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-30T03:00:00Z"));
    }

    // ---- trợ giúp ----

    /** Nguyên giá, hao mòn, phần chưa phân bổ của thẻ đang dùng phải bằng số dư 211, 214, 242. */
    void cardsMatchTheLedger(Company c) {
        List<BigDecimal> cards = inTenant(c, () -> {
            List<BigDecimal> sums = new ArrayList<>();
            for (String sql : List.of(
                    "select coalesce(sum(original_cost), 0) from acc.fixed_asset where status = 'ACTIVE'",
                    "select coalesce(-sum(accumulated_depreciation), 0) from acc.fixed_asset where status = 'ACTIVE'",
                    "select coalesce(sum(total_amount - allocated_amount), 0) from acc.deferred_expense where status = 'ACTIVE'")) {
                sums.add(jdbc.sql(sql).query(BigDecimal.class).single());
            }
            return sums;
        });
        assertThat(cards.get(0)).isEqualByComparingTo(balance(c, "211"));
        assertThat(cards.get(1)).isEqualByComparingTo(balance(c, "214"));
        assertThat(cards.get(2)).isEqualByComparingTo(balance(c, "242"));
    }

    BigDecimal balance(Company c, String prefix) {
        return inTenant(
                c,
                () -> jdbc.sql(
                                "select coalesce(sum(debit - credit), 0) from acc.journal_line where account_code like :p")
                        .param("p", prefix + "%")
                        .query(BigDecimal.class)
                        .single());
    }

    /** Dòng bút toán dạng "tài khoản N|C số tiền". */
    List<String> entry(Company c, Reply document) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                                select l.account_code || case when l.debit > 0 then ' N ' || l.debit else ' C ' || l.credit end
                                from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                                where e.source_doc_type = 'ASSET_DISPOSAL' and e.source_doc_id = :doc order by l.line_no
                                """)
                        .param("doc", UUID.fromString(document.text("id")))
                        .query(String.class)
                        .list());
    }

    String pendingWork(Company c) {
        return inTenant(
                c,
                () -> closeCheck
                        .pendingWork(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30))
                        .orElse(""));
    }

    Reply reverse(Company c, Reply original) throws Exception {
        return maker(
                c,
                postJson(
                        DISPOSALS + "/" + original.text("id") + "/reverse",
                        "{\"docDate\":\"2026-06-25\",\"reason\":\"Lập nhầm chứng từ ghi giảm\"}"));
    }

    Reply reversed(Company c, Reply original) throws Exception {
        return post(c, DISPOSALS, reverse(c, original));
    }

    Reply posted(Company c, String kind, String date, String... cards) throws Exception {
        return post(c, DISPOSALS, maker(c, postJson(DISPOSALS, disposal(c, kind, date, cards))));
    }

    Reply depreciate(Company c, int month) throws Exception {
        return post(c, DEPRECIATIONS, maker(c, postJson(DEPRECIATIONS, month(c, month))));
    }

    void allocate(Company c, int month) throws Exception {
        post(c, ALLOCATIONS, maker(c, postJson(ALLOCATIONS, month(c, month))));
    }

    Reply post(Company c, String base, Reply draft) throws Exception {
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        String path = base + "/" + draft.text("id");
        Reply waiting = maker(c, postJson(path + "/submit", "{}"));
        assertThat(waiting.status()).as(waiting.body().toString()).isEqualTo(200);
        Reply posted = approver(c, ifMatch(postJson(path + "/approve", "{}"), waiting, null));
        assertThat(posted.status()).as(posted.body().toString()).isEqualTo(200);
        assertThat(posted.text("status")).isEqualTo("POSTED");
        return posted;
    }

    static String asset(UUID id) {
        return "{\"fixedAssetId\":\"" + id + "\"}";
    }

    static String tool(UUID id) {
        return "{\"deferredExpenseId\":\"" + id + "\"}";
    }

    static String disposal(Company c, String kind, String date, String... cards) {
        return "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"" + date + "\",\"kind\":\"" + kind
                + "\",\"reason\":\"Không còn nhu cầu sử dụng\",\"minutesNo\":\"BB-01\",\"minutesDate\":\"" + date
                + "\",\"lines\":[" + String.join(",", cards) + "]}";
    }

    static String month(Company c, int month) {
        return "{\"orgUnitId\":\"" + c.unit() + "\",\"year\":2026,\"month\":" + month + "}";
    }

    UUID machine(Company c, String code, String cost, int months, String inService) throws Exception {
        return card(c, acquired(c, code, cost, months, inService, inService), "fixed_asset", "acquisition");
    }

    Reply acquired(Company c, String code, String cost, int months, String inService, String docDate) throws Exception {
        String base = "/api/asset-acquisitions";
        return post(
                c,
                base,
                maker(
                        c,
                        postJson(
                                base,
                                "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"" + docDate
                                        + "\",\"supplierId\":\"" + c.supplier() + "\",\"assetCode\":\"" + code
                                        + "\",\"assetName\":\"Máy\",\"assetOrgUnitId\":\"" + c.unit()
                                        + "\",\"assetAccount\":\"211\",\"accumulatedAccount\":\"2141\","
                                        + "\"expenseAccount\":\"6274\",\"cost\":\"" + cost
                                        + "\",\"vatAmount\":\"0\",\"usefulLifeMonths\":" + months
                                        + ",\"inServiceDate\":\"" + inService + "\",\"description\":\"Mua máy\"}")));
    }

    UUID tool(Company c, String code, String amount, int months, String date) throws Exception {
        String base = "/api/deferred-expense-recognitions";
        return card(
                c,
                post(
                        c,
                        base,
                        maker(
                                c,
                                postJson(
                                        base,
                                        "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"" + date
                                                + "\",\"supplierId\":\"" + c.supplier() + "\",\"cardCode\":\"" + code
                                                + "\",\"cardName\":\"Khuôn\",\"cardOrgUnitId\":\"" + c.unit()
                                                + "\",\"deferredAccount\":\"242\",\"expenseAccount\":\"6277\","
                                                + "\"amount\":\"" + amount + "\",\"vatAmount\":\"0\",\"periods\":"
                                                + months + ",\"allocationStart\":\"" + date
                                                + "\",\"description\":\"Mua khuôn\"}"))),
                "deferred_expense",
                "recognition");
    }

    UUID card(Company c, Reply source, String table, String column) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from acc." + table + " where " + column + "_id = :id")
                        .param("id", UUID.fromString(source.text("id")))
                        .query(UUID.class)
                        .single());
    }

    Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID unit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        assertThat(as(
                                tenant,
                                UUID.randomUUID(),
                                postJson("/api/fiscal-years", "{\"year\":2026}"),
                                "accounting.period:create")
                        .status())
                .isEqualTo(201);
        Reply supplier = as(
                tenant,
                UUID.randomUUID(),
                postJson(
                        "/api/suppliers",
                        "{\"code\":\"NCC\",\"name\":\"Công ty máy móc\",\"taxCode\":\"0109990002\",\"paymentTermDays\":30}"),
                "masterdata.supplier:create");
        assertThat(as(
                                tenant,
                                UUID.randomUUID(),
                                ifMatch(
                                        postJson("/api/suppliers/" + supplier.text("id") + "/approve", "{}"),
                                        supplier,
                                        null),
                                "masterdata.supplier:approve")
                        .status())
                .isEqualTo(200);
        return new Company(tenant, unit, UUID.fromString(supplier.text("id")), UUID.randomUUID(), UUID.randomUUID());
    }

    Reply maker(Company c, MockHttpServletRequestBuilder request) throws Exception {
        return as(c.tenant(), c.maker(), request, MAKER);
    }

    Reply approver(Company c, MockHttpServletRequestBuilder request) throws Exception {
        return as(c.tenant(), c.approver(), request, APPROVER);
    }

    Reply as(UUID tenant, UUID user, MockHttpServletRequestBuilder request, String... permissions) throws Exception {
        return reply(request.with(authentication(TestPrincipals.user(tenant, user, permissions))));
    }

    Reply reply(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mvc.perform(request).andReturn();
        String content = result.getResponse().getContentAsString();
        return new Reply(
                result.getResponse().getStatus(),
                content.isEmpty() ? json.createObjectNode() : json.readTree(content),
                result.getResponse().getHeader("ETag"));
    }

    static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, Reply current, @Nullable String body) {
        request.header("If-Match", Objects.requireNonNull(current.etag(), "etag"));
        return body == null
                ? request
                : request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }
}
