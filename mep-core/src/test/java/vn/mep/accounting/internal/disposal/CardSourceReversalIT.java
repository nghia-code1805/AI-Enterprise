package vn.mep.accounting.internal.disposal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TestPrincipals;

/**
 * Đảo chứng từ ghi tăng tài sản và ghi nhận chi phí 242 (ADR 0070) trên PostgreSQL thật; số lấy từ
 * {@code docs/phases/bo-sung/data/README.md}, tình huống 31 và 32. Đỏ thì xem lại phép tính, không sửa số.
 */
@MepWorkerIntegrationTest
class CardSourceReversalIT extends AssetCardTestSupport {

    private static final String ACQUISITIONS = "/api/asset-acquisitions";
    private static final String RECOGNITIONS = "/api/deferred-expense-recognitions";
    private static final String NOT_REVERSIBLE = "MEP-ACC-NOT-REVERSIBLE";
    private static final String REASON = "{\"docDate\":\"2026-06-25\",\"reason\":\"Ghi nhầm nhà cung cấp\"}";
    private static final String[] CHIEF = {
        "accounting.journal:read",
        "accounting.journal:create",
        "accounting.journal:approve",
        "accounting.open-item:read",
        "accounting.open-item:update",
        "accounting.open-item:cancel"
    };

    @Autowired
    DocumentIntegrityJob integrityJob;

    // ---- tình huống 31 ----

    @Test
    void reversingAnAcquisitionCancelsTheCardAndFreesItsCode() throws Exception {
        Company c = company();
        Reply source = machine(c);
        UUID card = card(c, source, "fixed_asset", "acquisition");
        assertThat(maker(c, postJson(ACQUISITIONS, machineBody(c))).text("code"))
                .isEqualTo("MEP-ACC-ASSET-CODE-TAKEN");

        Reply draft = reverse(c, ACQUISITIONS, source);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        assertThat(draft.text("reversalOfId")).isEqualTo(source.text("id"));
        assertThat(draft.text("description")).contains(source.text("docNo"), "Ghi nhầm nhà cung cấp");
        assertThat(reverse(c, ACQUISITIONS, source).text("code")).isEqualTo("MEP-ACC-ALREADY-REVERSED");
        String path = ACQUISITIONS + "/" + draft.text("id");
        assertThat(maker(c, ifMatch(put(path), draft, machineBody(c))).text("code"))
                .as("phiếu đảo không sửa được")
                .isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");

        Reply submitted = maker(c, postJson(path + "/submit", "{}"));
        assertThat(submitted.status()).as(submitted.body().toString()).isEqualTo(200);
        assertThat(reply(ifMatch(postJson(path + "/approve", "{}"), submitted, null)
                                .with(authentication(
                                        TestPrincipals.userWithoutMfa(c.tenant(), c.approver(), APPROVER))))
                        .text("code"))
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
        Reply posted = approver(c, ifMatch(postJson(path + "/approve", "{}"), submitted, null));
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");

        for (String account : List.of("211", "1332", "331")) {
            assertThat(balance(c, account)).as(account).isEqualByComparingTo("0");
        }
        assertThat(openPayables(c)).isEmpty();
        Reply cancelled = maker(c, get("/api/fixed-assets/" + card));
        assertThat(cancelled.text("status")).isEqualTo("CANCELLED");
        assertThat(cancelled.text("cancelledOn")).isEqualTo("2026-06-25");
        assertThat(cancelled.text("cancelDocId")).isEqualTo(posted.text("id"));
        assertThat(reverse(c, ACQUISITIONS, posted).text("detail")).contains("không đảo phiếu đảo");

        machine(c);
        cardsMatchTheLedger(c);
        integrityJob.run();
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select count(*) from plt.document_integrity_issue")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    @Test
    void aSettledPayableAndADepreciatedCardAreBothNamed() throws Exception {
        Company c = company();
        Reply source = machine(c);
        // Trình phiếu đảo khi còn sạch, rồi mới có người khớp công nợ và chạy khấu hao.
        Reply early = reverse(c, ACQUISITIONS, source);
        String path = ACQUISITIONS + "/" + early.text("id");
        Reply submitted = maker(c, postJson(path + "/submit", "{}"));
        String clearing = settle(c, prepaid(c));

        Reply refused = approver(c, ifMatch(postJson(path + "/approve", "{}"), submitted, null));
        assertThat(refused.text("code")).isEqualTo(NOT_REVERSIBLE);
        assertThat(refused.body().path("errors").size()).isEqualTo(1);

        clock.setInstant(java.time.Instant.parse("2026-07-31T03:00:00Z"));
        Reply run = depreciate(c, 7);
        refused = approver(c, ifMatch(postJson(path + "/approve", "{}"), submitted, null));
        assertThat(refused.errors()).contains("Công nợ của chứng từ", "đã khấu hao");
        assertThat(refused.body().path("errors").size()).isEqualTo(2);

        cancelClearing(c, clearing);
        refused = approver(c, ifMatch(postJson(path + "/approve", "{}"), submitted, null));
        assertThat(refused.errors()).contains("đã khấu hao").doesNotContain("Công nợ");
        Reply undone =
                post(c, DEPRECIATIONS, maker(c, postJson(DEPRECIATIONS + "/" + run.text("id") + "/reverse", "{}")));
        assertThat(undone.text("status")).isEqualTo("POSTED");
        Reply posted = approver(c, ifMatch(postJson(path + "/approve", "{}"), submitted, null));
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        cardsMatchTheLedger(c);
    }

    @Test
    void aWrittenOffCardIsNotCancelledUntilTheDisposalIsReversed() throws Exception {
        Company c = company();
        Reply source = machine(c);
        UUID card = card(c, source, "fixed_asset", "acquisition");
        Reply disposal = posted(c, "SCRAP", "2026-06-20", asset(card));
        Reply refused = reverse(c, ACQUISITIONS, source);
        assertThat(refused.text("code")).isEqualTo(NOT_REVERSIBLE);
        assertThat(refused.text("detail")).contains("đã ghi giảm");
        reversed(c, disposal);
        assertThat(post(c, ACQUISITIONS, reverse(c, ACQUISITIONS, source)).text("status"))
                .isEqualTo("POSTED");
        cardsMatchTheLedger(c);
    }

    /** Người duyệt phiếu đảo và người khớp công nợ cùng bấm: chỉ một bên xong. */
    @Test
    void aReversalAndAManualClearingNeverBothWin() throws Exception {
        Company c = company();
        Reply source = machine(c);
        String path = ACQUISITIONS + "/" + reverse(c, ACQUISITIONS, source).text("id");
        Reply submitted = maker(c, postJson(path + "/submit", "{}"));
        String clearing = clearingBody(c, prepaid(c));
        Queue<Callable<Reply>> actions = new ConcurrentLinkedQueue<>();
        actions.add(() -> approver(c, ifMatch(postJson(path + "/approve", "{}"), submitted, null)));
        actions.add(() -> chief(c, postJson("/api/open-item-clearings", clearing)));
        List<Concurrency.Outcome<Reply>> outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> Objects.requireNonNull(actions.poll()).call());
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).status() < 300)
                .containsExactlyInAnyOrder(true, false);
        cardsMatchTheLedger(c);
    }

    // ---- tình huống 32 ----

    @Test
    void reversingARecognitionKeepsTheCardOutOfTheAllocation() throws Exception {
        Company c = company();
        Reply source = insurance(c);
        UUID card = card(c, source, "deferred_expense", "recognition");
        Reply posted = post(c, RECOGNITIONS, reverse(c, RECOGNITIONS, source));
        assertThat(posted.text("reversalOfId")).isEqualTo(source.text("id"));
        for (String account : List.of("242", "1331", "331")) {
            assertThat(balance(c, account)).as(account).isEqualByComparingTo("0");
        }
        assertThat(openPayables(c)).isEmpty();
        Reply cancelled = maker(c, get("/api/deferred-expenses/" + card));
        assertThat(cancelled.text("status")).isEqualTo("CANCELLED");
        assertThat(cancelled.text("cancelDocId")).isEqualTo(posted.text("id"));
        assertThat(maker(
                                c,
                                ifMatch(
                                        put("/api/deferred-expenses/" + card),
                                        cancelled,
                                        "{\"name\":\"Tên khác\",\"orgUnitId\":\"" + c.unit()
                                                + "\",\"expenseAccount\":\"6277\"}"))
                        .errors())
                .contains("Thẻ đã hủy");
        assertThat(maker(c, postJson(DISPOSALS, disposal(c, "SCRAP", "2026-06-28", tool(card))))
                        .errors())
                .contains("đã hủy");
        assertThat(maker(c, postJson(ALLOCATIONS, month(c, 6))).status())
                .as("không còn thẻ nào để phân bổ")
                .isEqualTo(422);
        insurance(c);
        cardsMatchTheLedger(c);
    }

    @Test
    void anAllocatedCardIsNotCancelled() throws Exception {
        Company c = company();
        Reply source = insurance(c);
        allocate(c, 6);
        Reply refused = reverse(c, RECOGNITIONS, source);
        assertThat(refused.text("code")).isEqualTo(NOT_REVERSIBLE);
        assertThat(refused.text("detail")).contains("đã phân bổ");
    }

    /** Quyền của chứng từ gốc là đủ, và tenant khác không thấy. */
    @Test
    void reversingNeedsTheCreatePermissionOfTheSameTenant() throws Exception {
        Company c = company();
        Reply source = machine(c);
        String path = ACQUISITIONS + "/" + source.text("id") + "/reverse";
        assertThat(approver(c, postJson(path, REASON)).status()).isEqualTo(403);
        assertThat(maker(company(), postJson(path, REASON)).status()).isEqualTo(404);
        assertThat(maker(c, postJson(path, "{\"reason\":\"ngắn\"}")).status()).isEqualTo(400);
    }

    // ---- trợ giúp ----

    private Reply reverse(Company c, String base, Reply source) throws Exception {
        return maker(c, postJson(base + "/" + source.text("id") + "/reverse", REASON));
    }

    private Reply machine(Company c) throws Exception {
        return post(c, ACQUISITIONS, maker(c, postJson(ACQUISITIONS, machineBody(c))));
    }

    private static String machineBody(Company c) {
        return "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"2026-06-10\",\"supplierId\":\"" + c.supplier()
                + "\",\"assetCode\":\"MAY-06\",\"assetName\":\"Máy M6\",\"assetOrgUnitId\":\"" + c.unit()
                + "\",\"assetAccount\":\"211\",\"accumulatedAccount\":\"2141\",\"expenseAccount\":\"6274\","
                + "\"vatAccount\":\"1332\",\"cost\":\"50000000\",\"vatAmount\":\"5000000\",\"usefulLifeMonths\":50,"
                + "\"inServiceDate\":\"2026-06-10\",\"description\":\"Mua máy\"}";
    }

    private Reply insurance(Company c) throws Exception {
        return post(
                c,
                RECOGNITIONS,
                maker(
                        c,
                        postJson(
                                RECOGNITIONS,
                                "{\"orgUnitId\":\"" + c.unit() + "\",\"docDate\":\"2026-06-01\",\"supplierId\":\""
                                        + c.supplier() + "\",\"cardCode\":\"BH-01\",\"cardName\":\"Bảo hiểm\","
                                        + "\"cardOrgUnitId\":\"" + c.unit()
                                        + "\",\"deferredAccount\":\"242\",\"expenseAccount\":\"6277\","
                                        + "\"vatAccount\":\"1331\",\"amount\":\"12000000\",\"vatAmount\":\"1200000\","
                                        + "\"periods\":12,\"allocationStart\":\"2026-06-01\","
                                        + "\"description\":\"Bảo hiểm nhà xưởng\"}")));
    }

    private Reply chief(Company c, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return as(c.tenant(), c.maker(), request, CHIEF);
    }

    /** Trả trước nhà cung cấp 20.000.000 bằng phiếu kế toán; trả id khoản mở bên Nợ. */
    private UUID prepaid(Company c) throws Exception {
        Reply draft = chief(
                c,
                postJson(
                        "/api/journal-vouchers",
                        "{\"orgUnitId\":\"" + c.unit()
                                + "\",\"docDate\":\"2026-06-12\",\"description\":\"Trả trước\",\"lines\":["
                                + "{\"accountCode\":\"331\",\"debit\":\"20000000\",\"partnerType\":\"SUPPLIER\","
                                + "\"partnerId\":\"" + c.supplier() + "\"},"
                                + "{\"accountCode\":\"111\",\"credit\":\"20000000\"}]}"));
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        String path = "/api/journal-vouchers/" + draft.text("id");
        Reply submitted = chief(c, postJson(path + "/submit", "{}"));
        Reply posted = as(c.tenant(), c.approver(), ifMatch(postJson(path + "/approve", "{}"), submitted, null), CHIEF);
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        return openItem(c, "DEBIT");
    }

    private UUID openItem(Company c, String side) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from acc.open_item where side = :side and open_amount > 0")
                        .param("side", side)
                        .query(UUID.class)
                        .single());
    }

    private String clearingBody(Company c, UUID prepayment) {
        return "{\"items\":[{\"openItemId\":\"" + prepayment + "\",\"amount\":\"20000000\"},{\"openItemId\":\""
                + openItem(c, "CREDIT") + "\",\"amount\":\"20000000\"}]}";
    }

    private String settle(Company c, UUID prepayment) throws Exception {
        Reply clearing = chief(c, postJson("/api/open-item-clearings", clearingBody(c, prepayment)));
        assertThat(clearing.status()).as(clearing.body().toString()).isEqualTo(201);
        return "/api/open-item-clearings/"
                + clearing.body().path("clearing").path("id").asString();
    }

    private void cancelClearing(Company c, String clearing) throws Exception {
        Reply cancelled = chief(
                c,
                ifMatch(
                        postJson(clearing + "/cancel", "{\"reason\":\"Khớp nhầm khoản công nợ\"}"),
                        chief(c, get(clearing)),
                        null));
        assertThat(cancelled.status()).as(cancelled.body().toString()).isEqualTo(200);
    }

    private List<String> openPayables(Company c) {
        return inTenant(
                c,
                () -> jdbc.sql("select side || ' ' || open_amount from acc.open_item where open_amount > 0")
                        .query(String.class)
                        .list());
    }
}
