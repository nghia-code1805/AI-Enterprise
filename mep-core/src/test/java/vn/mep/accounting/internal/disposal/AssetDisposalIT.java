package vn.mep.accounting.internal.disposal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.CostingFixtures;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ (ADR 0070) trên PostgreSQL thật; số lấy từ
 * {@code docs/phases/bo-sung/data/README.md}, tình huống 23–28. Đỏ thì xem lại phép tính, không sửa số.
 */
@MepWorkerIntegrationTest
class AssetDisposalIT extends AssetCardTestSupport {

    // ---- ghi giảm ----

    @Test
    void sellingAHalfDepreciatedMachineBooksTheMissingMonthAndEmptiesItsAccounts() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        depreciate(c, 5);

        Reply draft = maker(c, postJson(DISPOSALS, disposal(c, "SALE", "2026-06-10", asset(m1))));
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        assertThat(draft.body().path("lines").get(0).path("accumulatedBefore").asString())
                .isEqualTo("8000000");
        assertThat(draft.text("totalDepreciation")).isEqualTo("2000000");
        assertThat(draft.text("totalWrittenOff")).isEqualTo("110000000");
        Reply posted = post(c, DISPOSALS, draft);
        assertThat(posted.text("docNo")).isEqualTo("GGTS-2026-000001");

        assertThat(entry(c, posted))
                .containsExactly(
                        "6274 N 2000000", "2141 C 2000000", "2141 N 10000000", "811 N 110000000", "211 C 120000000");
        assertThat(balance(c, "211")).isEqualByComparingTo("0");
        assertThat(balance(c, "214")).isEqualByComparingTo("0");
        Reply card = maker(c, get("/api/fixed-assets/" + m1));
        assertThat(card.text("status")).isEqualTo("DISPOSED");
        assertThat(card.text("disposedOn")).isEqualTo("2026-06-10");
        assertThat(card.text("disposalId")).isEqualTo(posted.text("id"));
        assertThat(card.text("accumulatedDepreciation")).isEqualTo("10000000");
        cardsMatchTheLedger(c);

        // Bảng tháng 6 chạy sau không có M1.
        machine(c, "M2", "60000000", 60, "2026-05-10");
        Reply june = maker(c, postJson(DEPRECIATIONS, month(c, 6)));
        assertThat(june.text("totalAmount")).isEqualTo("1000000");
        assertThat(maker(
                                c,
                                ifMatch(
                                        put("/api/fixed-assets/" + m1),
                                        card,
                                        "{\"name\":\"X\",\"orgUnitId\":\"" + c.unit()
                                                + "\",\"expenseAccount\":\"6274\"}"))
                        .status())
                .isEqualTo(422);
    }

    @Test
    void runningTheMonthFirstGivesTheSameFigures() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        depreciate(c, 6);
        assertThat(entry(c, posted(c, "SALE", "2026-06-10", asset(m1))))
                .containsExactly("2141 N 10000000", "811 N 110000000", "211 C 120000000");
        assertThat(balance(c, "627")).isEqualByComparingTo("10000000");
        cardsMatchTheLedger(c);
    }

    @Test
    void aLaterMonthAlreadyDepreciatedMustBeReversedFirst() throws Exception {
        Company c = company();
        clock.setInstant(Instant.parse("2026-07-31T03:00:00Z"));
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        depreciate(c, 7);
        Reply refused = maker(c, postJson(DISPOSALS, disposal(c, "SCRAP", "2026-06-10", asset(m1))));
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.text("code")).isEqualTo(INVALID);
        assertThat(refused.errors()).contains("đã khấu hao tháng sau");
        assertThat(entry(c, posted(c, "SCRAP", "2026-07-10", asset(m1))))
                .containsExactly("2141 N 12000000", "811 N 108000000", "211 C 120000000");
        cardsMatchTheLedger(c);
    }

    @Test
    void aMachineSoldInTheMonthItArrivedHasNoDepreciation() throws Exception {
        Company c = company();
        UUID m3 = machine(c, "M3", "90000000", 60, "2026-06-05");
        assertThat(entry(c, posted(c, "SALE", "2026-06-20", asset(m3))))
                .containsExactly("811 N 90000000", "211 C 90000000");
        cardsMatchTheLedger(c);
    }

    @Test
    void theLastMonthTakesTheRoundingAndLeavesNothingToWriteOff() throws Exception {
        clock.setInstant(Instant.parse("2026-12-31T03:00:00Z"));
        Company c = company();
        UUID m4 = card(c, acquired(c, "M4", "100000000", 36, "2023-12-15", "2026-04-12"), "fixed_asset", "acquisition");
        depreciate(c, 11);
        assertThat(entry(c, posted(c, "SCRAP", "2026-12-20", asset(m4))))
                .containsExactly("6274 N 2777770", "2141 C 2777770", "2141 N 100000000", "211 C 100000000");
        cardsMatchTheLedger(c);
    }

    @Test
    void oneDocumentTakesABrokenToolAndAMissingMachine() throws Exception {
        Company c = company();
        UUID c1 = tool(c, "C1", "24000000", 12, "2026-03-05");
        allocate(c, 5);
        UUID m5 = machine(c, "M5", "60000000", 4, "2026-03-10");
        depreciate(c, 6);

        Reply posted =
                posted(c, "LOSS", "2026-06-15", tool(c1), asset(m5).replace("}", ",\"writeOffAccount\":\"1381\"}"));
        assertThat(entry(c, posted))
                .containsExactly(
                        "2141 N 45000000", "1381 N 15000000", "6277 N 18000000", "211 C 60000000", "242 C 18000000");
        assertThat(maker(c, get("/api/deferred-expenses/" + c1)).text("status")).isEqualTo("ENDED");
        // Dòng của chứng từ chỉ có id: màn hình tra mã, tên của hai loại thẻ ở nhãn dùng chung.
        assertThat(maker(c, get("/api/labels/DEFERRED_EXPENSE").param("ids", c1.toString()))
                        .body()
                        .toString())
                .contains("\"code\":\"C1\"", "\"inactive\":true");
        assertThat(maker(c, get("/api/labels/FIXED_ASSET").param("ids", m5.toString()))
                        .body()
                        .toString())
                .contains("\"code\":\"M5\"", "\"inactive\":true");
        cardsMatchTheLedger(c);
        // Bảng phân bổ tháng 6 không còn thẻ nào đến hạn.
        assertThat(maker(c, postJson(ALLOCATIONS, month(c, 6))).text("code")).isEqualTo("MEP-ACC-ALLOCATION-INVALID");
    }

    // ---- điều kiện ----

    @Test
    void everyReasonIsReportedAtOnce() throws Exception {
        Company c = company();
        UUID gone = machine(c, "M1", "120000000", 60, "2026-01-15");
        posted(c, "SCRAP", "2026-06-10", asset(gone));
        UUID later = machine(c, "M2", "60000000", 60, "2026-06-20");
        UUID tool = tool(c, "C1", "24000000", 12, "2026-03-05");

        Reply refused = maker(
                c,
                postJson(
                        DISPOSALS,
                        disposal(
                                c,
                                "SCRAP",
                                "2026-06-15",
                                asset(gone),
                                asset(later).replace("}", ",\"writeOffAccount\":\"1381\"}"),
                                tool(tool).replace("}", ",\"writeOffAccount\":\"6417\"}"),
                                asset(UUID.randomUUID()))));
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.text("code")).isEqualTo(INVALID);
        assertThat(refused.errors())
                .contains(
                        "đã ghi giảm", "ngày ghi giảm không được trước ngày đó", "hoặc 1381", "(6277)", "Không có thẻ");

        Reply twice = maker(c, postJson(DISPOSALS, disposal(c, "SCRAP", "2026-06-25", asset(later), asset(later))));
        assertThat(twice.errors()).contains("đã có ở dòng khác");
        Reply both = maker(
                c,
                postJson(
                        DISPOSALS,
                        disposal(
                                c,
                                "SCRAP",
                                "2026-06-25",
                                "{\"fixedAssetId\":\"" + later + "\",\"deferredExpenseId\":\"" + tool + "\"}")));
        assertThat(both.errors()).contains("đúng một thẻ");
        Reply minutes = maker(
                c,
                postJson(
                        DISPOSALS,
                        disposal(c, "SCRAP", "2026-06-25", asset(later))
                                .replace("\"minutesDate\":\"2026-06-25\"", "\"minutesDate\":\"2026-06-26\"")));
        assertThat(minutes.errors()).contains("minutesDate");
    }

    @Test
    void aCardThatMovedSinceTheDraftMakesTheDocumentStale() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        Reply draft = maker(c, postJson(DISPOSALS, disposal(c, "SALE", "2026-06-10", asset(m1))));
        String path = DISPOSALS + "/" + draft.text("id");
        Reply waiting = maker(c, postJson(path + "/submit", "{}"));
        depreciate(c, 5);

        Reply stale = approver(c, ifMatch(postJson(path + "/approve", "{}"), waiting, null));
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.text("code")).isEqualTo(STALE);
        Reply returned =
                approver(c, ifMatch(postJson(path + "/return", "{\"comment\":\"Tính lại số liệu\"}"), waiting, null));
        Reply again = maker(c, ifMatch(postJson(path + "/recalculate", "{}"), returned, null));
        assertThat(again.text("totalDepreciation")).isEqualTo("2000000");
        assertThat(again.text("totalWrittenOff")).isEqualTo("110000000");

        // Sửa cả nội dung: đổi sang thẻ khác, ngày khác.
        UUID m2 = machine(c, "M2", "60000000", 60, "2026-05-10");
        Reply changed = maker(c, ifMatch(put(path), again, disposal(c, "LOSS", "2026-06-20", asset(m2), asset(m1))));
        assertThat(changed.status()).as(changed.body().toString()).isEqualTo(200);
        assertThat(changed.body().path("lines")).hasSize(2);
        assertThat(changed.text("docDate")).isEqualTo("2026-06-20");
        assertThat(maker(c, ifMatch(put(path), again, disposal(c, "LOSS", "2026-06-20", asset(m2))))
                        .status())
                .isEqualTo(409);
        assertThat(maker(c, ifMatch(delete(path), changed, null)).status()).isEqualTo(204);
    }

    @Test
    void aWaitingDepreciationRunWithTheCardMustBeRecalculated() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        machine(c, "M2", "60000000", 60, "2026-01-15");
        depreciate(c, 5);
        Reply run = maker(c, postJson(DEPRECIATIONS, month(c, 6)));
        assertThat(run.text("totalAmount")).isEqualTo("3000000");
        posted(c, "SCRAP", "2026-06-10", asset(m1));

        String path = DEPRECIATIONS + "/" + run.text("id");
        Reply stale = maker(c, postJson(path + "/submit", "{}"));
        assertThat(stale.text("code")).isEqualTo("MEP-ACC-DEPRECIATION-STALE");
        assertThat(stale.errors()).contains("đã ghi giảm");
        assertThat(maker(c, ifMatch(postJson(path + "/recalculate", "{}"), run, null))
                        .text("totalAmount"))
                .isEqualTo("1000000");
    }

    @Test
    void aClosedCostingMonthRefusesProductionOverhead() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        UUID m2 = machine(c, "M2", "90000000", 60, "2026-06-05");
        depreciate(c, 5);
        inTenant(c, () -> {
            CostingFixtures.closeMonth(jdbc, c.tenant(), YearMonth.of(2026, 6));
            return true;
        });
        Reply draft = maker(c, postJson(DISPOSALS, disposal(c, "SCRAP", "2026-06-10", asset(m1))));
        assertThat(maker(c, postJson(DISPOSALS + "/" + draft.text("id") + "/submit", "{}"))
                        .text("code"))
                .isEqualTo("MEP-ACC-COSTING-CLOSED");
        // Không có chi phí 627 thì không đụng giá thành.
        posted(c, "SCRAP", "2026-06-20", asset(m2));
    }

    // ---- đảo ----

    @Test
    void reversingGivesTheCardBackExactlyAsItWas() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        UUID c1 = tool(c, "C1", "24000000", 12, "2026-03-05");
        depreciate(c, 5);
        allocate(c, 5);
        Reply original = posted(c, "SALE", "2026-06-10", asset(m1), tool(c1));

        Reply reversal = reversed(c, original);
        assertThat(entry(c, reversal))
                .containsExactly(
                        "6274 C 2000000",
                        "2141 N 2000000",
                        "2141 C 10000000",
                        "6277 C 18000000",
                        "811 C 110000000",
                        "211 N 120000000",
                        "242 N 18000000");
        assertThat(balance(c, "211")).isEqualByComparingTo("120000000");
        assertThat(balance(c, "214")).isEqualByComparingTo("-8000000");
        assertThat(balance(c, "811")).isEqualByComparingTo("0");
        assertThat(maker(c, get("/api/fixed-assets/" + m1)).text("status")).isEqualTo("ACTIVE");
        cardsMatchTheLedger(c);
        depreciate(c, 6);
        assertThat(balance(c, "214")).isEqualByComparingTo("-10000000");

        // Ghi giảm lại được; phiếu đảo và chứng từ đã đảo thì không đảo nữa.
        posted(c, "SALE", "2026-06-12", asset(m1));
        assertThat(reverse(c, original).text("code")).isEqualTo("MEP-ACC-ALREADY-REVERSED");
        assertThat(reverse(c, reversal).errors()).contains("không đảo phiếu đảo");
        cardsMatchTheLedger(c);
    }

    @Test
    void aRunPostedWithoutTheCardBlocksTheReversal() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        machine(c, "M2", "60000000", 60, "2026-01-15");
        UUID c1 = tool(c, "C1", "24000000", 12, "2026-03-05");
        tool(c, "C2", "12000000", 12, "2026-03-05");
        depreciate(c, 5);
        allocate(c, 5);
        Reply original = posted(c, "SCRAP", "2026-06-10", asset(m1), tool(c1));
        Reply draft = reverse(c, original);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        Reply june = depreciate(c, 6);
        allocate(c, 6);

        // Cả lúc trình phiếu đảo đã lập lẫn lúc lập mới đều nêu hai lý do.
        Reply refused = maker(c, postJson(DISPOSALS + "/" + draft.text("id") + "/submit", "{}"));
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.text("code")).isEqualTo("MEP-ACC-NOT-REVERSIBLE");
        assertThat(refused.errors()).contains("khấu hao tháng đó trước", "phân bổ tháng đó trước");
        assertThat(maker(c, ifMatch(delete(DISPOSALS + "/" + draft.text("id")), draft, null))
                        .status())
                .isEqualTo(204);
        assertThat(reverse(c, original).errors()).contains("M1").doesNotContain("M2", "C2");
        assertThat(june.text("status")).isEqualTo("POSTED");
    }

    @Test
    void aRunHoldingADisposedCardCannotBeReversedBeforeTheDisposal() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        Reply june = depreciate(c, 6);
        posted(c, "SCRAP", "2026-06-10", asset(m1));
        Reply draft =
                maker(c, postJson(DEPRECIATIONS + "/" + june.text("id") + "/reverse", "{\"docDate\":\"2026-06-30\"}"));
        assertThat(maker(c, postJson(DEPRECIATIONS + "/" + draft.text("id") + "/submit", "{}"))
                        .errors())
                .contains("đảo chứng từ ghi giảm trước");
    }

    @Test
    void approvingAReversalNeedsTwoFactorLogin() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        Reply original = posted(c, "SCRAP", "2026-06-10", asset(m1));
        assertThat(maker(
                                c,
                                postJson(
                                        DISPOSALS + "/" + original.text("id") + "/reverse",
                                        "{\"docDate\":\"2026-06-09\",\"reason\":\"Lập nhầm chứng từ ghi giảm\"}"))
                        .errors())
                .contains("docDate");
        Reply draft = reverse(c, original);
        String path = DISPOSALS + "/" + draft.text("id");
        assertThat(maker(c, ifMatch(postJson(path + "/recalculate", "{}"), draft, null))
                        .status())
                .isEqualTo(409);
        Reply waiting = maker(c, postJson(path + "/submit", "{}"));
        MockHttpServletRequestBuilder approve = ifMatch(postJson(path + "/approve", "{}"), waiting, null);
        assertThat(reply(approve.with(
                                authentication(TestPrincipals.userWithoutMfa(c.tenant(), c.approver(), APPROVER))))
                        .text("code"))
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
    }

    // ---- quyền, tách nhiệm, kỳ, tenant, đồng thời ----

    @Test
    void theDocumentIsGuardedByPermissionSeparationPeriodAndTenant() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        String body = disposal(c, "SALE", "2026-06-10", asset(m1));
        assertThat(as(c.tenant(), c.maker(), postJson(DISPOSALS, body), "accounting.asset-disposal:read")
                        .status())
                .isEqualTo(403);
        Reply draft = maker(c, postJson(DISPOSALS, body));
        String path = DISPOSALS + "/" + draft.text("id");
        assertThat(pendingWork(c)).contains("1 chứng từ ghi giảm");
        Reply waiting = maker(c, postJson(path + "/submit", "{}"));
        assertThat(as(
                                c.tenant(),
                                c.maker(),
                                ifMatch(postJson(path + "/approve", "{}"), waiting, null),
                                "accounting.asset-disposal:approve")
                        .text("code"))
                .isEqualTo("MEP-PLT-SELF-APPROVAL");
        Reply approved = approver(c, ifMatch(postJson(path + "/approve", "{}"), waiting, null));
        assertThat(approved.text("status")).isEqualTo("POSTED");
        assertThat(pendingWork(c)).isEmpty();
        assertThat(maker(c, get(path + "/history")).body())
                .extracting(event -> event.path("action").asString())
                .containsExactly("EDIT", "SUBMIT", "APPROVE");
        assertThat(maker(c, get(DISPOSALS + "?from=2026-06-01&to=2026-06-30&status=POSTED&kind=SALE"))
                        .body()
                        .path("items"))
                .hasSize(1);
        assertThat(maker(c, get(DISPOSALS + "?from=2026-06-01&to=2026-06-30&kind=LOSS"))
                        .body()
                        .path("items"))
                .isEmpty();

        assertThat(as(TenantFixtures.TENANT_B, UUID.randomUUID(), get(path), "accounting.asset-disposal:read")
                        .status())
                .isEqualTo(404);
        for (String table : List.of("asset_disposal", "asset_disposal_line")) {
            assertThat(AsTenantUser.count(
                            MepPostgres.APP,
                            TenantFixtures.TENANT_B,
                            "select count(*) from acc." + table + " where tenant_id = '" + c.tenant() + "'"))
                    .isZero();
        }
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        c.tenant(),
                        "update acc.asset_disposal_line set written_off_amount = 1 where asset_disposal_id = '"
                                + draft.text("id") + "'"))
                .isEqualTo("MEP02");
    }

    @Test
    void twoDocumentsForOneCardOnlyLetOneThrough() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        Queue<MockHttpServletRequestBuilder> approvals = new ConcurrentLinkedQueue<>();
        for (int i = 0; i < 2; i++) {
            String path = DISPOSALS + "/"
                    + maker(c, postJson(DISPOSALS, disposal(c, "SALE", "2026-06-10", asset(m1))))
                            .text("id");
            approvals.add(ifMatch(postJson(path + "/approve", "{}"), maker(c, postJson(path + "/submit", "{}")), null));
        }
        List<Concurrency.Outcome<Reply>> outcomes = Concurrency.runTogether(
                2, Duration.ofSeconds(30), () -> approver(c, Objects.requireNonNull(approvals.poll())));
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).status())
                .containsExactlyInAnyOrder(200, 422);
        assertThat(balance(c, "211")).isEqualByComparingTo("0");
        cardsMatchTheLedger(c);
    }

    @Test
    void aDisposalAndARunOfTheSameMonthNeverDepreciateTwice() throws Exception {
        Company c = company();
        UUID m1 = machine(c, "M1", "120000000", 60, "2026-01-15");
        depreciate(c, 5);
        String disposal = DISPOSALS + "/"
                + maker(c, postJson(DISPOSALS, disposal(c, "SALE", "2026-06-10", asset(m1))))
                        .text("id");
        String run = DEPRECIATIONS + "/"
                + maker(c, postJson(DEPRECIATIONS, month(c, 6))).text("id");
        Queue<MockHttpServletRequestBuilder> approvals = new ConcurrentLinkedQueue<>();
        for (String path : List.of(disposal, run)) {
            approvals.add(ifMatch(postJson(path + "/approve", "{}"), maker(c, postJson(path + "/submit", "{}")), null));
        }
        List<Concurrency.Outcome<Reply>> outcomes = Concurrency.runTogether(
                2, Duration.ofSeconds(30), () -> approver(c, Objects.requireNonNull(approvals.poll())));
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).status())
                .containsExactlyInAnyOrder(200, 409);
        assertThat(balance(c, "627")).isEqualByComparingTo("10000000");
        cardsMatchTheLedger(c);
    }
}
