package vn.mep.purchasing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.TestPrincipals;

/**
 * Đảo hóa đơn mua (ADR 0068, bổ sung lát 2 mục 3) qua API thật, theo số tính tay ở {@code docs/phases/bo-sung/data/README.md} mục 10 và 12: đỏ
 * thì xem lại chương trình, không sửa số cho khớp.
 */
class SupplierInvoiceReversalIT extends PurchasingApiScenario {

    private static final String RUNS = "/api/depreciation-runs";
    private static final String PAYMENTS = "/api/payments";
    private static final String NOT_REVERSIBLE = "MEP-PUR-NOT-REVERSIBLE";

    @Test
    void reversingAnInvoiceAfterPartOfTheGoodsLeftSplitsThePriceDifferenceAgain() {
        Company c = company();
        String receipt = receive(c, "100", "10000");
        String receiptLine = receiptLine(c);
        String wrong = post(c, INVOICES, goodsInvoice(c, "0000123", receiptLine, "100", "10500"));
        assertBalances(c, "152 1050000", "3388 0", "632 0", "642 0", "1331 105000", "331 -1155000");

        settle(
                c,
                MOVES,
                make(
                        c,
                        MOVES,
                        "{\"moveType\":\"OVERHEAD\",\"docDate\":\"" + DAY + "\",\"warehouseId\":\"" + c.warehouse()
                                + "\",\"lines\":[{\"itemId\":\"" + c.raw() + "\",\"uomId\":\"" + c.uom()
                                + "\",\"quantity\":\"60\",\"expenseAccountCode\":\"6422\",\"expenseOrgUnitId\":\""
                                + c.org() + "\"}]}"),
                "POSTED");
        assertBalances(c, "152 420000", "3388 0", "632 0", "642 630000", "1331 105000", "331 -1155000");

        assertThat(maker(c, postJson(INVOICES, goodsInvoice(c, "0000123", receiptLine, "1", "10200")))
                        .code())
                .as("dòng nhận hàng đã lên hết hóa đơn")
                .isNotEmpty();
        String reversal = make(c, INVOICES + "/" + wrong + "/reverse", reversalBody(REVERSAL_DAY));
        settle(c, INVOICES, reversal, "APPROVED");
        assertThat(checker(c, get(INVOICES + "/" + reversal)).text("status")).isEqualTo("POSTED");
        assertBalances(c, "152 400000", "3388 -1000000", "632 -30000", "642 630000", "1331 0", "331 0");
        assertThat(entry(c, "SUPPLIER_INVOICE", reversal))
                .as("ảnh đổi bên của bút toán gốc")
                .containsExactlyInAnyOrder("152 -50000", "3388 -1000000", "1331 -105000", "331 1155000");
        assertThat(entry(c, "PURCHASE_REVALUATION", reversal))
                .as("chia lại theo 40 cái còn tồn")
                .containsExactlyInAnyOrder("152 30000", "632 -30000");
        assertInventoryMatchesLedger(c);

        String right = post(c, INVOICES, goodsInvoice(c, "0000123", receiptLine, "100", "10200"));
        assertBalances(c, "152 408000", "3388 0", "632 -18000", "642 630000", "1331 102000", "331 -1122000");
        assertInventoryMatchesLedger(c);
        JsonNode cost = maker(c, get("/api/reports/sales/reconciliation?from=2026-06-01&to=2026-06-30"))
                .body()
                .path("cost");
        assertThat(cost.path("ledger").asString("")).as(cost.toString()).isEqualTo("-18000");
        assertThat(cost.path("difference").asString("")).isEqualTo("0");
        assertThat(count(c, "select count(*) from acc.open_item where open_amount <> 0"))
                .as("chỉ hóa đơn đúng còn mở")
                .isEqualTo(1);

        // Đảo cả hóa đơn đúng rồi thì phiếu nhập đảo được không? Không: 60 cái đã xuất. Nhưng lý do "đã lên hóa đơn"
        // không còn.
        settle(c, INVOICES, make(c, INVOICES + "/" + right + "/reverse", reversalBody(REVERSAL_DAY)), "APPROVED");
        Reply receiptReversal = maker(c, postJson(MOVES + "/" + receipt + "/reverse", "{\"note\":\"Nhập nhầm kho\"}"));
        assertThat(receiptReversal.code()).isNotEqualTo("MEP-PUR-RECEIPT-INVOICED");
        assertNoIntegrityIssue(c);
    }

    @Test
    void aReversalWithoutPriceDifferenceHasNoRevaluationAndTheNumberIsTakenUntilItIsApproved() {
        Company c = company();
        receive(c, "10", "10000");
        String line = receiptLine(c);
        String invoice = post(c, INVOICES, goodsInvoice(c, "HD-1", line, "4", "10000"));
        assertThat(maker(c, postJson(INVOICES, goodsInvoice(c, "hd-1", line, "1", "10000")))
                        .code())
                .as("không phân biệt hoa thường")
                .isEqualTo("MEP-PUR-INVOICE-INVALID");
        String reversal = make(c, INVOICES + "/" + invoice + "/reverse", reversalBody(REVERSAL_DAY));
        assertThat(maker(c, postJson(INVOICES, goodsInvoice(c, "HD-1", line, "1", "10000")))
                        .code())
                .as("phiếu đảo còn nháp thì số chưa dùng lại được")
                .isEqualTo("MEP-PUR-INVOICE-INVALID");
        settle(c, INVOICES, reversal, "APPROVED");
        assertThat(entry(c, "PURCHASE_REVALUATION", reversal)).isEmpty();
        assertThat(count(c, "select count(*) from acc.posting_event where status <> 'POSTED'"))
                .isZero();
        assertThat(maker(c, postJson(INVOICES, goodsInvoice(c, "HD-1", line, "10", "10000")))
                        .status())
                .as("cả 10 cái lập lại được hóa đơn")
                .isEqualTo(201);
    }

    @Test
    void aServiceInvoiceIsReversedOnceByTwoPeopleWithTwoFactorLogin() {
        Company c = company();
        String body = serviceInvoice(c, "DV-1");
        String draft = make(c, INVOICES, body);
        assertThat(reverse(c, draft, REVERSAL_DAY).code()).as("còn nháp").isEqualTo(NOT_REVERSIBLE);
        settle(c, INVOICES, draft, "APPROVED");
        assertBalances(c, "627 10000000", "1331 1000000", "331 -11000000");

        assertThat(maker(c, postJson(INVOICES + "/" + draft + "/reverse", "{\"reason\":\"  ngắn   \"}"))
                        .code())
                .isEqualTo("MEP-API-VALIDATION");
        assertThat(reverse(c, draft, "2026-06-14").code())
                .as("trước ngày hóa đơn")
                .isEqualTo("MEP-API-VALIDATION");
        assertThat(call(
                                TestPrincipals.user(c.tenant(), UUID.randomUUID(), "purchasing.supplier-invoice:read"),
                                postJson(INVOICES + "/" + draft + "/reverse", reversalBody(REVERSAL_DAY)))
                        .status())
                .isEqualTo(403);
        Company other = company();
        assertThat(reverse(other, draft, REVERSAL_DAY).status()).isEqualTo(404);

        Reply created = reverse(c, draft, null);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(created.text("docDate")).as("ngày trống là hôm nay").isEqualTo("2026-06-30");
        assertThat(created.text("reversalOfId")).isEqualTo(draft);
        assertThat(created.text("description")).contains("HDMV-2026-000001", "Nhập nhầm hóa đơn");
        assertThat(maker(c, get(INVOICES + "/" + draft)).text("reversedById")).isEqualTo(created.text("id"));
        String path = INVOICES + "/" + created.text("id");
        assertThat(reverse(c, draft, REVERSAL_DAY).code()).isEqualTo("MEP-PUR-ALREADY-REVERSED");
        assertThat(maker(
                                c,
                                put(path)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body)
                                        .header("If-Match", etag(c, path)))
                        .code())
                .isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        assertThat(maker(c, delete(path).header("If-Match", etag(c, path))).status())
                .isEqualTo(204);

        String reversal = make(c, INVOICES + "/" + draft + "/reverse", reversalBody(REVERSAL_DAY));
        path = INVOICES + "/" + reversal;
        assertThat(maker(c, postJson(path + "/submit", "{}")).status()).isEqualTo(200);
        assertThat(maker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)))
                        .code())
                .as("người lập không tự duyệt")
                .startsWith("MEP-PLT-");
        assertThat(call(
                                TestPrincipals.userWithoutMfa(c.tenant(), c.checker(), STAFF),
                                postJson(path + "/approve", "{}").header("If-Match", etag(c, path)))
                        .code())
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
        assertThat(checker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)))
                        .text("status"))
                .isEqualTo("APPROVED");
        processor.processBatch();
        assertBalances(c, "627 0", "1331 0", "331 0");
        assertThat(count(c, "select count(*) from acc.open_item where open_amount <> 0"))
                .isZero();
        assertThat(reverse(c, reversal, REVERSAL_DAY).code())
                .as("không đảo phiếu đảo")
                .isEqualTo(NOT_REVERSIBLE);
        post(c, INVOICES, body);
        assertBalances(c, "627 10000000", "331 -11000000");
        assertNoIntegrityIssue(c);
    }

    @Test
    void anAssetInvoiceIsReversedOnlyAfterItsPaymentAndDepreciationAreUndone() {
        Company c = company();
        String invoice = post(c, INVOICES, assetInvoice(c, "TS-1"));
        String payment = pay(c, invoice, "2000000");
        on("2026-07-31");
        String run = post(c, RUNS, depreciation(c, 7));
        assertBalances(c, "211 120000000", "214 -2000000", "1332 12000000", "331 -130000000");
        String july = "2026-07-31";

        Reply refused = reverse(c, invoice, july);
        assertThat(refused.code()).isEqualTo(NOT_REVERSIBLE);
        assertThat(refused.body().path("errors")).as("nêu cả hai lý do một lần").hasSize(2);
        assertThat(refused.text("detail")).contains("đã trả tiền", "HDMV-2026-000001-1 đã khấu hao");

        settle(c, PAYMENTS, make(c, PAYMENTS + "/" + payment + "/reverse", reversalBody(july)), "APPROVED");
        assertThat(reverse(c, invoice, july).body().path("errors")).hasSize(1);
        settle(c, RUNS, make(c, RUNS + "/" + run + "/reverse", "{\"docDate\":\"" + july + "\"}"), "POSTED");
        settle(c, INVOICES, make(c, INVOICES + "/" + invoice + "/reverse", reversalBody(july)), "APPROVED");
        assertBalances(c, "211 0", "214 0", "1332 0", "331 0");

        JsonNode card = maker(c, get("/api/fixed-assets")).body().path("items").get(0);
        assertThat(card.path("status").asString("")).isEqualTo("CANCELLED");
        assertThat(card.path("cancelledOn").asString("")).isEqualTo(july);
        String path = "/api/fixed-assets/" + card.path("id").asString("");
        assertThat(maker(
                                c,
                                put(path)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"Máy khác\",\"orgUnitId\":\"" + c.workshop()
                                                + "\",\"expenseAccount\":\"6274\"}")
                                        .header("If-Match", etag(c, path)))
                        .code())
                .isEqualTo("MEP-ACC-ASSET-INVALID");

        post(c, INVOICES, assetInvoice(c, "TS-1"));
        on("2026-08-31");
        Reply august = maker(c, postJson(RUNS, depreciation(c, 8)));
        assertThat(august.body().path("lines")).as(august.body().toString()).hasSize(1);
        assertThat(august.body().path("lines").get(0).path("assetId").asString(""))
                .as("chỉ thẻ của hóa đơn nhập lại")
                .isNotEqualTo(card.path("id").asString(""));
        assertNoIntegrityIssue(c);
    }

    @Test
    void depreciationPostedBeforeTheReversalEntrySendsTheEventToTheErrorQueue() {
        Company c = company();
        String invoice = post(c, INVOICES, assetInvoice(c, "TS-1"));
        on("2026-07-31");
        String run = submitted(c, RUNS, depreciation(c, 7));
        String reversal = submitted(c, INVOICES + "/" + invoice + "/reverse", reversalBody("2026-07-31"));
        approve(c, INVOICES, reversal, "APPROVED");
        approve(c, RUNS, run, "POSTED");
        processor.processBatch();
        JsonNode event = maker(c, get("/api/posting-events?status=ERROR"))
                .body()
                .path("items")
                .get(0);
        assertThat(event.path("errorCode").asString("")).as(event.toString()).isEqualTo("MEP-ACC-REVERSAL-BLOCKED");
        String path = "/api/posting-events/" + event.path("id").asString("");
        assertThat(maker(c, get(path)).text("errorDetail")).contains("đã khấu hao");
        assertThat(checker(c, get(INVOICES + "/" + reversal)).text("status")).isEqualTo("APPROVED");
        assertBalances(c, "211 120000000", "214 -2000000");

        settle(c, RUNS, make(c, RUNS + "/" + run + "/reverse", "{\"docDate\":\"2026-07-31\"}"), "POSTED");
        Reply retried = maker(c, postJson(path + "/retry", "{}").header("If-Match", etag(c, path)));
        assertThat(retried.text("status")).as(retried.body().toString()).isEqualTo("POSTED");
        assertBalances(c, "211 0", "214 0", "1332 0", "331 0");
        assertThat(count(c, "select count(*) from acc.fixed_asset where status = 'CANCELLED'"))
                .isEqualTo(1);
    }

    @Test
    void twoPeopleNeitherEnterOneNumberTwiceNorReverseOneInvoiceTwice() {
        Company c = company();
        String body = serviceInvoice(c, "DV-9");
        List<Concurrency.Outcome<Reply>> entered =
                Concurrency.runTogether(2, Duration.ofSeconds(60), () -> maker(c, postJson(INVOICES, body)));
        assertThat(entered)
                .extracting(outcome -> outcomeOf(outcome.value()))
                .containsExactlyInAnyOrder("201", "MEP-PUR-INVOICE-INVALID");
        String invoice = entered.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .filter(reply -> reply.status() == 201)
                .findFirst()
                .orElseThrow()
                .text("id");
        settle(c, INVOICES, invoice, "APPROVED");
        assertThat(Concurrency.runTogether(2, Duration.ofSeconds(60), () -> reverse(c, invoice, REVERSAL_DAY)))
                .extracting(outcome -> outcomeOf(outcome.value()))
                .containsExactlyInAnyOrder("201", "MEP-PUR-ALREADY-REVERSED");
    }

    private Reply reverse(Company c, String invoice, @Nullable String day) {
        return maker(
                c,
                postJson(
                        INVOICES + "/" + invoice + "/reverse",
                        day == null ? "{\"reason\":\"Nhập nhầm hóa đơn\"}" : reversalBody(day)));
    }

    private static String serviceInvoice(Company c, String number) {
        return invoice(
                c,
                "SERVICE",
                number,
                "\"serviceLines\":[{\"description\":\"Sửa máy\",\"expenseAccount\":\"6277\",\"expenseOrgUnitId\":\""
                        + c.workshop() + "\",\"amount\":\"10000000\",\"vatCategory\":\"STANDARD\"}]");
    }

    private static String assetInvoice(Company c, String number) {
        return invoice(
                c,
                "ASSET",
                number,
                "\"assetLines\":[{\"assetName\":\"Máy cưa\",\"assetOrgUnitId\":\"" + c.workshop()
                        + "\",\"assetAccount\":\"211\",\"accumulatedAccount\":\"2141\",\"expenseAccount\":\"6274\","
                        + "\"usefulLifeMonths\":60,\"inServiceDate\":\"" + DAY
                        + "\",\"amount\":\"120000000\",\"vatCategory\":\"STANDARD\"}]");
    }

    private static String depreciation(Company c, int month) {
        return "{\"orgUnitId\":\"" + c.org() + "\",\"year\":2026,\"month\":" + month + "}";
    }

    private String pay(Company c, String invoice, String amount) {
        String cash = make(
                c,
                "/api/cash-accounts",
                "{\"code\":\"TM\",\"name\":\"Quỹ\",\"kind\":\"CASH\",\"ledgerAccountCode\":\"111\",\"orgUnitId\":\""
                        + c.org() + "\"}");
        return post(
                c,
                PAYMENTS,
                "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"cashAccountId\":\"" + cash
                        + "\",\"supplierId\":\"" + c.supplier() + "\",\"payeeName\":\"Nhà cung cấp\",\"amount\":\""
                        + amount + "\",\"description\":\"Trả một phần\",\"lines\":[{\"settleDocType\":"
                        + "\"SUPPLIER_INVOICE\",\"settleDocId\":\"" + invoice + "\",\"amount\":\"" + amount + "\"}]}");
    }
}
