package vn.mep.accounting.internal.disposal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;

/**
 * Phạm vi đơn vị của phiếu kế toán, tài sản và chi phí 242 (ADR 0074, TK-287): công ty có hai chi nhánh A và B, người của A không thấy, không
 * mở, không ghi được chứng từ và thẻ của B. Kèm tìm kiếm và bộ lọc của các danh sách đó (LO-51).
 */
@MepWorkerIntegrationTest
@CoversDocumentScope({"JOURNAL_VOUCHER", "ASSET_ACQUISITION", "DEFERRED_EXPENSE_RECOGNITION", "ASSET_DISPOSAL"})
class AccountingScopeIT extends AssetCardTestSupport {

    private static final String VOUCHERS = "/api/journal-vouchers";
    private static final String ACQUISITIONS = "/api/asset-acquisitions";
    private static final String RECOGNITIONS = "/api/deferred-expense-recognitions";
    private static final String ASSETS = "/api/fixed-assets";
    private static final String EXPENSES = "/api/deferred-expenses";
    private static final String RANGE = "?from=2026-01-01&to=2026-06-30";
    private static final Set<String> ALL = Stream.concat(
                    Stream.concat(Stream.of(MAKER), Stream.of(APPROVER)),
                    Stream.of("accounting.journal:read", "accounting.journal:create", "accounting.journal:approve"))
            .collect(Collectors.toUnmodifiableSet());

    private Company a;
    private Company b;
    private CurrentUser inA;
    private CurrentUser inB;
    private CurrentUser everywhere;

    @BeforeEach
    void branches() throws Exception {
        Company base = company();
        a = branchOf(base);
        b = branchOf(base);
        inA = user(a.unit());
        inB = user(b.unit());
        everywhere = user(base.unit());
    }

    @Test
    void journalVouchersStayInTheirBranch() throws Exception {
        writesStayInTheBranch(VOUCHERS, voucher(a, "Phí ngân hàng"), voucher(b, "Lãi tiền gửi"));

        String filtered = VOUCHERS + RANGE;
        JsonNode mine = ok(get(filtered + "&q=phi ngan"), everywhere).path("items");
        assertThat(ids(mine)).hasSize(1);
        assertThat(mine.get(0).path("totalDebit").asString()).isEqualTo("55000");
        assertThat(ids(ok(get(filtered + "&partnerId=" + a.supplier()), everywhere)
                        .path("items")))
                .hasSize(2);
        assertThat(ids(ok(get(filtered + "&partnerId=" + a.supplier() + "&accountCode=33"), everywhere)
                        .path("items")))
                .hasSize(2);
        assertThat(ids(ok(get(filtered + "&partnerId=" + a.supplier() + "&accountCode=642"), everywhere)
                        .path("items")))
                .as("đối tượng và tài khoản phải cùng ở một dòng")
                .isEmpty();
        assertThat(ids(ok(get(filtered + "&orgUnitId=" + b.unit()), everywhere).path("items")))
                .hasSize(1);
    }

    @Test
    void acquisitionsRecognitionsAndTheirCardsStayInTheirBranch() throws Exception {
        writesStayInTheBranch(ACQUISITIONS, acquisition(a, "MA"), acquisition(b, "MB"));
        writesStayInTheBranch(RECOGNITIONS, recognition(a, "TA"), recognition(b, "TB"));

        for (String cards : List.of(ASSETS, EXPENSES)) {
            JsonNode all = ok(get(cards + "?sort=code,asc"), everywhere).path("items");
            assertThat(ids(all)).as("duyệt xong hai chứng từ thì có hai thẻ").hasSize(2);
            String own = all.get(0).path("id").asString();
            String other = all.get(1).path("id").asString();
            assertThat(ids(ok(get(cards), inA).path("items"))).containsExactly(own);
            assertThat(ids(ok(get(cards + "?q=khuon may&status=ACTIVE"), everywhere)
                            .path("items")))
                    .hasSize(2);
            assertThat(ids(ok(get(cards + "?status=CANCELLED"), everywhere).path("items")))
                    .isEmpty();
            assertThat(call(get(cards + "/" + other), inA).status()).isEqualTo(404);
            assertThat(call(rename(cards + "/" + other, b), inA).status()).isEqualTo(403);
            assertThat(call(rename(cards + "/" + own, b), inA).status())
                    .as("không chuyển thẻ sang đơn vị mình không giữ quyền")
                    .isEqualTo(403);
            assertThat(call(rename(cards + "/" + own, a), inA).status()).isEqualTo(200);
        }
    }

    @Test
    void disposalsStayInTheirBranchAndTakeOnlyItsCards() throws Exception {
        UUID ofA = machine(a, "MA", "12000000", 12, "2026-01-05");
        UUID spare = machine(a, "MA2", "12000000", 12, "2026-01-05");
        UUID ofB = machine(b, "MB", "12000000", 12, "2026-01-05");

        Reply foreign = call(postJson(DISPOSALS, disposal(a, "SCRAP", "2026-01-20", asset(ofB))), inA);
        assertThat(foreign.status()).isEqualTo(403);
        assertThat(foreign.text("detail")).contains("dòng 1");

        writesStayInTheBranch(
                DISPOSALS,
                disposal(a, "SCRAP", "2026-01-20", asset(ofA)),
                disposal(b, "SALE", "2026-01-20", asset(ofB)));
        assertThat(ids(ok(get(DISPOSALS + RANGE + "&missingInvoice=true"), everywhere)
                        .path("items")))
                .hasSize(1);
        assertThat(ids(ok(get(DISPOSALS + RANGE + "&missingInvoice=true"), inA).path("items")))
                .isEmpty();
        assertThat(spare).isNotEqualTo(ofA);
    }

    // ---- công cụ ----

    /** Nháp của mỗi chi nhánh một chứng từ; thử mọi thao tác từ chi nhánh A lên chứng từ của B, rồi duyệt cả hai. */
    private void writesStayInTheBranch(String base, String ofA, String ofB) throws Exception {
        String own = created(base, ofA, inA);
        String other = created(base, ofB, inB);

        assertThat(ids(ok(get(base + RANGE), inA).path("items"))).containsExactly(own);
        assertThat(ids(ok(get(base + RANGE), everywhere).path("items"))).containsExactlyInAnyOrder(own, other);
        assertThat(call(get(base + "/" + other), inA).status()).isEqualTo(404);
        assertThat(call(get(base + "/" + other + "/history"), inA).status()).isEqualTo(404);
        forbidden(postJson(base, ofB));
        forbidden(match(json(put(base + "/" + other), ofB), other, base));
        forbidden(match(json(put(base + "/" + other), ofA), other, base));
        forbidden(match(json(put(base + "/" + own), ofB), own, base));
        assertThat(call(match(json(put(base + "/" + own), ofA), own, base), inA).status())
                .isEqualTo(200);
        forbidden(match(delete(base + "/" + other), other, base));
        forbidden(postJson(base + "/" + other + "/submit", "{}"));
        ok(postJson(base + "/" + own + "/submit", "{}"), inA);
        ok(postJson(base + "/" + other + "/submit", "{}"), inB);
        forbidden(match(postJson(base + "/" + other + "/approve", "{}"), other, base));
        forbidden(match(postJson(base + "/" + other + "/return", "{\"comment\":\"Sai số tiền\"}"), other, base));
        for (String id : List.of(own, other)) {
            assertThat(ok(match(postJson(base + "/" + id + "/approve", "{}"), id, base), everywhere)
                            .path("status")
                            .asString())
                    .isEqualTo("POSTED");
        }
        String reverse = "{\"docDate\":\"2026-06-20\",\"reason\":\"Lập nhầm chi nhánh\"}";
        if (base.equals(VOUCHERS)) {
            reverse = "{\"docDate\":\"2026-06-20\"}";
        }
        forbidden(postJson(base + "/" + other + "/reverse", reverse));
        if (base.equals(DISPOSALS)) {
            return;
        }
        // Phiếu đảo còn nháp cũng hiện ở chứng từ gốc, để màn hình không mời đảo lần nữa.
        Reply reversal = call(postJson(base + "/" + other + "/reverse", reverse), inB);
        assertThat(reversal.status()).as(reversal.body().toString()).isEqualTo(201);
        assertThat(ok(get(base + "/" + other), inB).path("reversedById").asString())
                .isEqualTo(reversal.text("id"));
        ok(get(base + RANGE), inB)
                .path("items")
                .forEach(row -> assertThat(row.path("reversedById").isNull()
                                || row.path("reversedById").isMissingNode())
                        .isEqualTo(!row.path("id").asString().equals(other)));
        assertThat(call(match(delete(base + "/" + reversal.text("id")), reversal.text("id"), base), inB)
                        .status())
                .isEqualTo(204);
    }

    private MockHttpServletRequestBuilder match(MockHttpServletRequestBuilder request, String id, String base)
            throws Exception {
        return request.header("If-Match", call(get(base + "/" + id), everywhere).etag());
    }

    private MockHttpServletRequestBuilder rename(String uri, Company unit) throws Exception {
        String expense = uri.startsWith(ASSETS) ? "6274" : "6277";
        return json(
                        put(uri),
                        "{\"name\":\"Khuôn máy\",\"orgUnitId\":\"" + unit.unit() + "\",\"expenseAccount\":\"" + expense
                                + "\"}")
                .header("If-Match", call(get(uri), everywhere).etag());
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private void forbidden(MockHttpServletRequestBuilder request) throws Exception {
        Reply reply = call(request, inA);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(403);
        assertThat(reply.text("code")).isEqualTo("MEP-API-FORBIDDEN");
    }

    private String created(String base, String body, CurrentUser user) throws Exception {
        Reply reply = call(postJson(base, body), user);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply.text("id");
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, CurrentUser user) throws Exception {
        Reply reply = call(request, user);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply.body();
    }

    private Reply call(MockHttpServletRequestBuilder request, CurrentUser user) throws Exception {
        return reply(request.with(authentication(new MepAuthenticationToken(user))));
    }

    private static List<String> ids(JsonNode items) {
        return items.valueStream().map(item -> item.path("id").asString()).toList();
    }

    private static String voucher(Company c, String description) {
        return "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"2026-05-12\",\"description\":\"" + description
                + "\",\"lines\":[{\"accountCode\":\"6427\",\"debit\":\"55000\"},{\"accountCode\":\"331\",\"credit\":\"55000\""
                + ",\"partnerType\":\"SUPPLIER\",\"partnerId\":\"" + c.supplier() + "\"}]}";
    }

    private static String acquisition(Company c, String code) {
        return "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"2026-05-12\",\"supplierId\":\"" + c.supplier()
                + "\",\"assetCode\":\"" + code + "\",\"assetName\":\"Khuôn máy\",\"assetOrgUnitId\":\"" + c.unit()
                + "\",\"assetAccount\":\"211\",\"accumulatedAccount\":\"2141\",\"expenseAccount\":\"6274\""
                + ",\"cost\":\"12000000\",\"vatAmount\":\"0\",\"usefulLifeMonths\":12"
                + ",\"inServiceDate\":\"2026-05-12\",\"description\":\"Mua máy\"}";
    }

    private static String recognition(Company c, String code) {
        return "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"2026-05-12\",\"supplierId\":\"" + c.supplier()
                + "\",\"cardCode\":\"" + code + "\",\"cardName\":\"Khuôn máy\",\"cardOrgUnitId\":\"" + c.unit()
                + "\",\"deferredAccount\":\"242\",\"expenseAccount\":\"6277\",\"amount\":\"6000000\",\"vatAmount\":\"0\""
                + ",\"periods\":6,\"allocationStart\":\"2026-05-01\",\"description\":\"Mua khuôn\"}";
    }

    private static Company branchOf(Company base) {
        return new Company(
                base.tenant(),
                TenantFixtures.newBranch(base.tenant(), base.unit()),
                base.supplier(),
                base.maker(),
                base.approver());
    }

    /** Người mới, mọi quyền giao ở {@code unit}. */
    private CurrentUser user(UUID unit) {
        UUID id = UUID.randomUUID();
        return new CurrentUser(
                id,
                a.tenant(),
                "user-" + id,
                "user",
                ALL.stream().map(code -> new PermissionGrant(code, unit)).collect(Collectors.toUnmodifiableSet()));
    }
}
