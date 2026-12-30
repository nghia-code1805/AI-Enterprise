package vn.mep.purchasing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hàng trả nhà cung cấp, giảm công nợ và nhà cung cấp hoàn tiền (ADR 0068, bổ sung lát 2 mục 4–6) qua API thật, theo số tính tay ở
 * {@code docs/phases/bo-sung/data/README.md} mục 8, 9, 11, 14: đỏ thì xem lại chương trình, không sửa số cho khớp.
 */
class PurchaseReturnIT extends PurchasingApiScenario {

    private static final String NOTES = "/api/supplier-credit-notes";
    private static final String RECEIPTS = "/api/receipts";
    private static final String PAYMENTS = "/api/payments";
    private static final String VOUCHERS = "/api/journal-vouchers";

    private int reportCalls;

    // ---- số tính tay

    @ParameterizedTest
    @CsvSource({"MOVING_AVERAGE, 1836000, 4000", "FIFO, 1832000, 8000"})
    void goodsAlreadyInvoicedAreReturnedBeforeOrAfterTheCreditNote(String method, String stock, String cogs) {
        for (boolean goodsFirst : new boolean[] {true, false}) {
            Company c = company();
            useCosting(c, method);
            openingStock(c, "100", "10400", "1040000");
            receive(c, "100", "10000");
            String line = receiptLine(c);
            String invoice = post(c, INVOICES, goodsInvoice(c, "HD-1", line, "100", "10000"));
            assertBalances(c, "152 2040000", "3388 0", "632 0", "1331 100000", "331 -1100000");
            String move;
            if (goodsFirst) {
                move = giveBack(c, line, "20");
                assertBalances(c, "152 " + stock, "3388 200000", "632 " + cogs, "1331 100000", "331 -1100000");
                assertThat(state(c, "AWAITING_CREDIT_NOTE")).isEqualTo(1);
                post(c, NOTES, creditReturn(c, invoice, "DC-1", "20", null));
            } else {
                Reply draft = maker(c, postJson(NOTES, creditReturn(c, invoice, "DC-1", "20", null)));
                assertThat(draft.body().path("warnings").get(0).asString("")).contains("còn phải xuất trả hàng");
                assertThat(draft.text("totalAmount")).isEqualTo("220000");
                settle(c, NOTES, draft.text("id"), "APPROVED");
                assertBalances(c, "152 2040000", "3388 -200000", "632 0", "1331 80000", "331 -880000");
                assertThat(state(c, "AWAITING_RETURN")).isEqualTo(1);
                move = giveBack(c, line, "20");
            }
            assertBalances(c, "152 " + stock, "3388 0", "632 " + cogs, "1331 80000", "331 -880000");
            assertThat(state(c, "AWAITING_RETURN") + state(c, "AWAITING_CREDIT_NOTE") + state(c, "AWAITING_INVOICE"))
                    .as("hai bước đã khớp")
                    .isZero();
            assertMatches(c, cogs);

            Reply tooMany = maker(c, postJson(MOVES + "/from-source", returnBody(orderOf(c, line), line, "81", "")));
            assertThat(tooMany.code()).isEqualTo("MEP-INV-STOCK-MOVE-INVALID");
            assertThat(tooMany.body().toString()).contains("80.0000");
            settle(c, MOVES, make(c, MOVES + "/" + move + "/reverse", "{\"note\":\"Trả nhầm\"}"), "POSTED");
            assertBalances(c, "152 2040000", "3388 -200000", "632 0", "1331 80000", "331 -880000");
            assertMatches(c, "0");
            assertNoIntegrityIssue(c);
        }
    }

    @Test
    void goodsReturnedBeforeTheInvoiceEndUpTheSameWhetherTheInvoiceCoversEightyOrAHundred() {
        Company netInvoice = company();
        receive(netInvoice, "100", "10000");
        giveBack(netInvoice, receiptLine(netInvoice), "20");
        assertBalances(netInvoice, "152 800000", "3388 -800000", "632 0");
        assertThat(state(netInvoice, "AWAITING_INVOICE")).isEqualTo(1);
        post(netInvoice, INVOICES, goodsInvoice(netInvoice, "HD-1", receiptLine(netInvoice), "80", "10300"));
        assertBalances(netInvoice, "152 824000", "3388 0", "632 0", "1331 82400", "331 -906400");
        assertMatches(netInvoice, "0");

        Company full = company();
        receive(full, "100", "10000");
        String line = receiptLine(full);
        giveBack(full, line, "20");
        Reply draft = maker(full, postJson(INVOICES, goodsInvoice(full, "HD-1", line, "100", "10300")));
        assertThat(draft.body().path("warnings").get(0).asString("")).contains("hàng đã trả nhà cung cấp");
        settle(full, INVOICES, draft.text("id"), "APPROVED");
        assertBalances(full, "152 824000", "3388 200000", "632 6000", "1331 103000", "331 -1133000");
        post(full, NOTES, creditReturn(full, draft.text("id"), "DC-1", "20", null));
        assertBalances(full, "152 824000", "3388 0", "632 0", "1331 82400", "331 -906400");
        assertMatches(full, "0");
        assertThat(state(full, "AWAITING_CREDIT_NOTE")).isZero();
        assertNoIntegrityIssue(full);
    }

    @Test
    void anAllowanceAfterPaymentIsRefundedAndBothAreReversedInOrder() {
        Company c = company();
        receive(c, "100", "10000");
        String invoice = post(c, INVOICES, goodsInvoice(c, "HD-1", receiptLine(c), "100", "10000"));
        consume(c, "70");
        String cash = cashAccount(c);
        post(
                c,
                PAYMENTS,
                money(
                        c,
                        cash,
                        "\"supplierId\":\"" + c.supplier() + "\",\"payeeName\":\"NCC\"",
                        "1100000",
                        "SUPPLIER_INVOICE",
                        invoice));
        // Hàng rời kho vào 6422 thay cho bán, nên 632 chỉ có phần giảm giá.
        assertBalances(c, "152 300000", "642 700000", "632 0", "1331 100000", "331 0", "111 -1100000");

        String note = post(c, NOTES, allowance(c, invoice, "DC-1", "100000"));
        assertBalances(c, "152 270000", "632 -70000", "1331 90000", "331 110000");
        String refund = post(c, RECEIPTS, refund(c, cash, "110000", note));
        assertBalances(c, "152 270000", "632 -70000", "1331 90000", "331 0", "111 -990000");
        assertThat(openItems(c)).isZero();
        Reply refused = reverseNote(c, note);
        assertThat(refused.code()).isEqualTo("MEP-PUR-NOT-REVERSIBLE");
        assertThat(refused.text("detail")).contains("đã hoàn tiền");
        assertThat(maker(c, postJson(INVOICES + "/" + invoice + "/reverse", reversalBody(REVERSAL_DAY)))
                        .text("detail"))
                .contains("chứng từ giảm công nợ GCN-2026-000001");

        settle(c, RECEIPTS, make(c, RECEIPTS + "/" + refund + "/reverse", reversalBody(REVERSAL_DAY)), "APPROVED");
        consume(c, "10");
        assertBalances(c, "152 180000", "642 790000", "632 -70000", "331 110000", "111 -1100000");
        String reversal = reverseNote(c, note).text("id");
        settle(c, NOTES, reversal, "APPROVED");
        assertBalances(c, "152 200000", "642 790000", "632 10000", "1331 100000", "331 0");
        assertThat(entry(c, "PURCHASE_REVALUATION", reversal)).containsExactlyInAnyOrder("152 -10000", "632 10000");
        assertMatches(c, "10000");
        assertNoIntegrityIssue(c);
    }

    @Test
    void theLastStepOfAReceiptTakesTheRemainingProvisionalAmount() {
        Company c = company();
        receive(c, "3", "33333.6667");
        assertBalances(c, "3388 -100001");
        String line = receiptLine(c);
        giveBack(c, line, "1");
        assertBalances(c, "3388 -66667");
        post(c, INVOICES, goodsInvoice(c, "HD-1", line, "1", "33334"));
        assertBalances(c, "3388 -33333");
        post(c, INVOICES, goodsInvoice(c, "HD-2", line, "1", "33334"));
        assertBalances(c, "3388 0");
        assertThat(state(c, "AWAITING_INVOICE")).isZero();
    }

    // ---- luật

    @Test
    void creditNotesNeverExceedTheInvoiceAndTheLastOneTakesTheRemainingTax() {
        Company c = company();
        receive(c, "3", "33335");
        String invoice = post(c, INVOICES, goodsInvoice(c, "HD-1", receiptLine(c), "3", "33335"));
        assertBalances(c, "1331 10001", "331 -110006");
        String first = post(c, NOTES, creditReturn(c, invoice, "DC-1", "1", null));
        assertThat(maker(c, get(NOTES + "/" + first)).text("vatAmount")).isEqualTo("3334");
        assertThat(maker(c, postJson(NOTES, creditReturn(c, invoice, "dc-1", "1", null)))
                        .code())
                .as("số hóa đơn điều chỉnh đã nhập, không phân biệt hoa thường")
                .isEqualTo("MEP-PUR-CREDIT-NOTE-INVALID");
        assertThat(maker(c, postJson(NOTES, creditReturn(c, invoice, "DC-2", "2.5", null)))
                        .code())
                .isEqualTo("MEP-PUR-CREDIT-EXCEEDS-INVOICE");
        assertThat(maker(c, postJson(NOTES, creditReturn(c, invoice, "DC-2", "1", "66671")))
                        .code())
                .isEqualTo("MEP-PUR-CREDIT-EXCEEDS-INVOICE");
        assertThat(maker(c, postJson(NOTES, creditReturn(c, invoice, "DC-2", "2", "0")))
                        .code())
                .as("tổng bằng 0")
                .isEqualTo("MEP-PUR-CREDIT-NOTE-INVALID");
        String withQuantity = creditReturn(c, invoice, "DC-2", "1", "1000").replace("RETURN", "ALLOWANCE");
        assertThat(maker(c, postJson(NOTES, withQuantity)).code()).isEqualTo("MEP-PUR-CREDIT-NOTE-INVALID");

        String waiting = submitted(c, NOTES, creditReturn(c, invoice, "DC-2", "2", null));
        assertThat(maker(c, get(NOTES + "/" + waiting)).text("vatAmount")).isEqualTo("6667");
        String other = submitted(c, NOTES, allowance(c, invoice, "DC-3", "100"));
        approve(c, NOTES, other, "APPROVED");
        processor.processBatch();
        String path = NOTES + "/" + waiting;
        assertThat(checker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)))
                        .code())
                .as("phần còn lại đã giảm bởi chứng từ khác")
                .isEqualTo("MEP-PUR-CREDIT-EXCEEDS-INVOICE");
    }

    @Test
    void creditNotesNeedAPostedGoodsInvoiceOfTheSameTenantAndTheRightPermission() {
        Company c = company();
        receive(c, "10", "10000");
        String line = receiptLine(c);
        String draft = make(c, INVOICES, goodsInvoice(c, "HD-1", line, "10", "10000"));
        assertThat(maker(c, postJson(NOTES, creditReturn(c, draft, "DC-1", "1", null)))
                        .code())
                .as("hóa đơn chưa ghi sổ")
                .isEqualTo("MEP-PUR-CREDIT-NOTE-INVALID");
        settle(c, INVOICES, draft, "APPROVED");
        String body = creditReturn(c, draft, "DC-1", "1", null);
        assertThat(maker(company(), postJson(NOTES, body)).code())
                .as("doanh nghiệp khác không thấy hóa đơn")
                .isEqualTo("MEP-PUR-CREDIT-NOTE-INVALID");
        assertThat(call(
                                TestPrincipals.user(
                                        c.tenant(), UUID.randomUUID(), "purchasing.supplier-credit-note:read"),
                                postJson(NOTES, body))
                        .status())
                .isEqualTo(403);
        String note = make(c, NOTES, body);
        Reply hidden = call(
                TestPrincipals.newUser(c.tenant(), "purchasing.supplier-credit-note:read"), get(NOTES + "/" + note));
        assertThat(hidden.status()).isEqualTo(200);
        assertThat(hidden.body().path("totalAmount").isNull())
                .as("thiếu quyền xem giá mua")
                .isTrue();
        assertThat(maker(company(), get(NOTES + "/" + note)).status()).isEqualTo(404);
        String path = NOTES + "/" + note;
        assertThat(maker(
                                c,
                                put(path)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(creditReturn(c, draft, "DC-1", "2", "19000"))
                                        .header("If-Match", etag(c, path)))
                        .text("totalAmount"))
                .isEqualTo("20900");
        settle(c, NOTES, note, "APPROVED");
        assertBalances(c, "3388 -20000", "632 1000", "1331 8100", "331 -89100");
        JsonNode page = maker(c, get(NOTES + "?from=2026-06-01&to=2026-06-30&supplierInvoiceId=" + draft))
                .body();
        assertThat(page.path("items")).hasSize(1);
        String reversal = submitted(c, path + "/reverse", reversalBody(REVERSAL_DAY));
        assertThat(call(
                                TestPrincipals.userWithoutMfa(c.tenant(), c.checker(), STAFF),
                                postJson(NOTES + "/" + reversal + "/approve", "{}")
                                        .header("If-Match", etag(c, NOTES + "/" + reversal)))
                        .code())
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
        approve(c, NOTES, reversal, "APPROVED");
        processor.processBatch();
        assertBalances(c, "3388 0", "632 0", "1331 10000", "331 -110000");
        settle(c, INVOICES, make(c, INVOICES + "/" + draft + "/reverse", reversalBody(REVERSAL_DAY)), "APPROVED");
        assertBalances(c, "3388 -100000", "1331 0", "331 0");
    }

    @Test
    void aReceiptWithReturnedGoodsIsNotReversedUntilTheReturnIs() {
        Company c = company();
        String receipt = receive(c, "10", "10000");
        String move = giveBack(c, receiptLine(c), "4");
        String body = "{\"note\":\"Nhập nhầm\"}";
        String reversal = make(c, MOVES + "/" + receipt + "/reverse", body);
        String path = MOVES + "/" + reversal;
        assertThat(maker(c, postJson(path + "/submit", "{}")).status()).isEqualTo(200);
        assertThat(checker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)))
                        .code())
                .as("điều kiện đảo xét lúc duyệt")
                .isEqualTo("MEP-PUR-RECEIPT-IN-USE");
        settle(c, MOVES, make(c, MOVES + "/" + move + "/reverse", body), "POSTED");
        approve(c, MOVES, reversal, "POSTED");
        processor.processBatch();
        assertBalances(c, "152 0", "3388 0", "632 0");
    }

    @Test
    void lotTrackedGoodsAreReturnedFromTheLotTheyCameIn() {
        Company base = company();
        UUID item = AsTenantUser.callAsUser(
                base.tenant(),
                UUID.randomUUID(),
                () -> items.create("SON", "Sơn", ItemType.RAW_MATERIAL, null, base.uom(), ItemTracking.LOT, false, null)
                        .requireId(),
                MASTER);
        Company c = new Company(
                base.tenant(),
                base.org(),
                base.workshop(),
                base.uom(),
                item,
                base.warehouse(),
                base.supplier(),
                base.maker(),
                base.checker());
        receiveLot(c, "10", "L1");
        String first = receiptLine(c);
        receiveLot(c, "10", "L2");
        String order = orderOf(c, first);
        String wrong = make(c, MOVES + "/from-source", returnBody(order, first, "2", ",\"lotNo\":\"L2\""));
        Reply refused = maker(c, postJson(MOVES + "/" + wrong + "/submit", "{}"));
        assertThat(refused.code()).as(refused.body().toString()).isEqualTo("MEP-PUR-REFERENCE-INVALID");
        String right = make(c, MOVES + "/from-source", returnBody(order, first, "2", ""));
        assertThat(maker(c, get(MOVES + "/" + right))
                        .body()
                        .path("lines")
                        .get(0)
                        .path("lotNo")
                        .asString(""))
                .as("lô điền sẵn theo lần nhận")
                .isEqualTo("L1");
        settle(c, MOVES, right, "POSTED");
        String all = make(
                c,
                MOVES + "/from-source",
                "{\"sourceDocType\":\"PURCHASE_ORDER\",\"sourceDocId\":\"" + order
                        + "\",\"moveType\":\"PURCHASE_RETURN\",\"docDate\":\"" + DAY + "\"}");
        assertThat(maker(c, get(MOVES + "/" + all))
                        .body()
                        .path("lines")
                        .get(0)
                        .path("quantity")
                        .asString(""))
                .as("không nêu dòng thì là mọi phần còn trả được")
                .startsWith("8");
    }

    @Test
    void aSupplierNoLongerTradedWithStillPaysBackAnAdvance() {
        Company c = company();
        String cash = cashAccount(c);
        AsTenantUser.callAsUser(
                c.tenant(),
                UUID.randomUUID(),
                () -> suppliers.deactivate(c.supplier(), 1),
                "masterdata.supplier:update");
        assertThat(maker(c, postJson(RECEIPTS, refund(c, cash, "500000", null).replace("supplierId", "customerId")))
                        .code())
                .isEqualTo("MEP-API-VALIDATION");
        String receipt = post(c, RECEIPTS, refund(c, cash, "500000", null));
        assertBalances(c, "111 500000", "331 -500000");
        assertThat(maker(c, get(RECEIPTS + "/" + receipt)).text("unallocatedAmount"))
                .isEqualTo("500000");
    }

    // ---- đồng thời

    @Test
    void twoReturnsOfOneReceiptDoNotExceedIt() {
        Company c = company();
        receive(c, "100", "10000");
        String line = receiptLine(c);
        List<String> moves = List.of(
                submitReturn(c, line, "60").text("id"),
                submitReturn(c, line, "60").text("id"));
        assertThat(approveTogether(c, Map.of(moves.get(0), MOVES, moves.get(1), MOVES)))
                .containsExactlyInAnyOrder("200", "MEP-PUR-RETURN-EXCEEDS-RECEIPT");
        processor.processBatch();
        assertBalances(c, "152 400000", "3388 -400000");
    }

    @Test
    void anInvoiceIsNotReversedAndCreditedAtTheSameTime() {
        Company c = company();
        receive(c, "10", "10000");
        String invoice = post(c, INVOICES, goodsInvoice(c, "HD-1", receiptLine(c), "10", "10000"));
        String reversal = submitted(c, INVOICES + "/" + invoice + "/reverse", reversalBody(REVERSAL_DAY));
        String note = submitted(c, NOTES, creditReturn(c, invoice, "DC-1", "4", null));
        // Chứng từ giảm công nợ đang chờ duyệt đã chặn việc đảo, nên chỉ nó qua, dù ai tới trước.
        assertThat(approveTogether(c, Map.of(reversal, INVOICES, note, NOTES)))
                .containsExactlyInAnyOrder("200", "MEP-PUR-NOT-REVERSIBLE");
        processor.processBatch();
        assertBalances(c, "3388 -40000", "331 -66000");
    }

    @Test
    void anInvoiceAndItsCreditNoteLeadBackToTheOrder() {
        Company c = company();
        receive(c, "10", "10000");
        String line = receiptLine(c);
        String order = orderOf(c, line);
        String invoice = post(c, INVOICES, goodsInvoice(c, "HD-1", line, "10", "10000"));
        JsonNode shown =
                maker(c, get(INVOICES + "/" + invoice)).body().path("lines").get(0);
        assertThat(shown.path("purchaseOrderId").asString("")).isEqualTo(order);
        assertThat(shown.path("stockMoveId").asString("")).hasSize(36);
        assertThat(shown.path("receivedOn").asString("")).isNotEmpty();
        post(c, NOTES, creditReturn(c, invoice, "DC-1", "4", null));
        String range = NOTES + "?from=2000-01-01&to=2999-12-31&purchaseOrderId=";
        assertThat(maker(c, get(range + order)).body().path("totalItems").asInt(-1))
                .isEqualTo(1);
        assertThat(maker(c, get(range + UUID.randomUUID()))
                        .body()
                        .path("totalItems")
                        .asInt(-1))
                .isZero();
    }

    @Test
    void whoeverReadsSupplierInvoicesAlsoReadsThePriceTolerance() {
        Company c = company();
        String settings = "/api/purchasing-settings";
        Reply seen = call(TestPrincipals.newUser(c.tenant(), "purchasing.supplier-invoice:read"), get(settings));
        assertThat(seen.status()).isEqualTo(200);
        assertThat(seen.text("priceTolerancePercent")).isNotEmpty();
        Reply refused = call(TestPrincipals.newUser(c.tenant(), "purchasing.order:read"), get(settings));
        assertThat(refused.status()).isEqualTo(403);
    }

    // ---- bước dùng chung

    private List<String> approveTogether(Company c, Map<String, String> documents) {
        List<Map.Entry<String, String>> entries = List.copyOf(documents.entrySet());
        AtomicInteger next = new AtomicInteger();
        return Concurrency.runTogether(2, Duration.ofSeconds(60), () -> {
                    Map.Entry<String, String> entry = entries.get(next.getAndIncrement());
                    String path = entry.getValue() + "/" + entry.getKey();
                    return checker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)));
                })
                .stream()
                .map(outcome -> java.util.Objects.requireNonNull(outcome.value()))
                .map(reply -> reply.status() == 200 ? "200" : reply.code())
                .toList();
    }

    /** Tồn sẵn, kèm phiếu kế toán để sổ cái có cùng giá trị. */
    private void openingStock(Company c, String quantity, String unitCost, String value) {
        settle(
                c,
                MOVES,
                make(
                        c,
                        MOVES,
                        "{\"moveType\":\"OPENING\",\"docDate\":\"2026-06-01\",\"warehouseId\":\"" + c.warehouse()
                                + "\",\"lines\":[{\"itemId\":\"" + c.raw() + "\",\"uomId\":\"" + c.uom()
                                + "\",\"quantity\":\"" + quantity + "\",\"unitCost\":\"" + unitCost + "\"}]}"),
                "POSTED");
        settle(
                c,
                VOUCHERS,
                make(
                        c,
                        VOUCHERS,
                        "{\"orgUnitId\":\"" + c.org()
                                + "\",\"docDate\":\"2026-06-01\",\"description\":\"Tồn sẵn\",\"lines\":["
                                + "{\"accountCode\":\"152\",\"debit\":\"" + value
                                + "\"},{\"accountCode\":\"41111\",\"credit\":\"" + value + "\"}]}"),
                "POSTED");
    }

    /** Xuất dùng chung vào 6422. */
    private void consume(Company c, String quantity) {
        settle(
                c,
                MOVES,
                make(
                        c,
                        MOVES,
                        "{\"moveType\":\"OVERHEAD\",\"docDate\":\"" + DAY + "\",\"warehouseId\":\"" + c.warehouse()
                                + "\",\"lines\":[{\"itemId\":\"" + c.raw() + "\",\"uomId\":\"" + c.uom()
                                + "\",\"quantity\":\"" + quantity
                                + "\",\"expenseAccountCode\":\"6422\",\"expenseOrgUnitId\":\"" + c.org() + "\"}]}"),
                "POSTED");
    }

    private String orderOf(Company c, String receiptLine) {
        return inTenant(
                c,
                () -> jdbc.sql("select purchase_order_id from pur.receipt_line where id = :id")
                        .param("id", UUID.fromString(receiptLine))
                        .query(UUID.class)
                        .single()
                        .toString());
    }

    private static String returnBody(String order, String receiptLine, String quantity, String extra) {
        return "{\"sourceDocType\":\"PURCHASE_ORDER\",\"sourceDocId\":\"" + order
                + "\",\"moveType\":\"PURCHASE_RETURN\",\"docDate\":\"" + DAY + "\",\"lines\":[{\"sourceLineId\":\""
                + receiptLine + "\",\"quantity\":\"" + quantity + "\"" + extra + "}]}";
    }

    /** Lập và trình phiếu xuất trả. */
    private Reply submitReturn(Company c, String receiptLine, String quantity) {
        String id = make(c, MOVES + "/from-source", returnBody(orderOf(c, receiptLine), receiptLine, quantity, ""));
        return maker(c, postJson(MOVES + "/" + id + "/submit", "{}"));
    }

    private String giveBack(Company c, String receiptLine, String quantity) {
        Reply submitted = submitReturn(c, receiptLine, quantity);
        assertThat(submitted.status()).as(submitted.body().toString()).isEqualTo(200);
        approve(c, MOVES, submitted.text("id"), "POSTED");
        processor.processBatch();
        return submitted.text("id");
    }

    private void receiveLot(Company c, String quantity, String lot) {
        String orders = "/api/purchase-orders";
        String order = make(
                c,
                orders,
                "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"supplierId\":\"" + c.supplier()
                        + "\",\"warehouseId\":\"" + c.warehouse()
                        + "\",\"description\":\"Mua sơn\",\"lines\":[{\"itemId\":\"" + c.raw() + "\",\"uomId\":\""
                        + c.uom() + "\",\"quantity\":\"" + quantity + "\",\"unitPrice\":\"10000\"}]}");
        settle(c, orders, order, "APPROVED");
        String orderLine = inTenant(
                c,
                () -> jdbc.sql("select id from pur.purchase_order_line where purchase_order_id = :id")
                        .param("id", UUID.fromString(order))
                        .query(UUID.class)
                        .single()
                        .toString());
        settle(
                c,
                MOVES,
                make(
                        c,
                        MOVES + "/from-source",
                        "{\"sourceDocType\":\"PURCHASE_ORDER\",\"sourceDocId\":\"" + order + "\",\"docDate\":\"" + DAY
                                + "\",\"lines\":[{\"sourceLineId\":\"" + orderLine + "\",\"quantity\":\"" + quantity
                                + "\",\"lotNo\":\"" + lot + "\"}]}"),
                "POSTED");
    }

    private String creditReturn(Company c, String invoice, String number, String quantity, @Nullable String amount) {
        return note(
                c,
                invoice,
                "RETURN",
                number,
                "\"quantity\":\"" + quantity + "\"" + (amount == null ? "" : ",\"amount\":\"" + amount + "\""));
    }

    private String allowance(Company c, String invoice, String number, String amount) {
        return note(c, invoice, "ALLOWANCE", number, "\"amount\":\"" + amount + "\"");
    }

    private String note(Company c, String invoice, String kind, String number, String line) {
        String invoiceLine = maker(c, get(INVOICES + "/" + invoice))
                .body()
                .path("lines")
                .get(0)
                .path("id")
                .asString("");
        return "{\"kind\":\"" + kind + "\",\"supplierInvoiceId\":\"" + invoice + "\",\"docDate\":\"" + DAY
                + "\",\"invoiceSeries\":\"C26TAA\",\"invoiceNo\":\"" + number + "\",\"invoiceDate\":\"" + DAY
                + "\",\"description\":\"Giảm công nợ\",\"lines\":[{\"supplierInvoiceLineId\":\"" + invoiceLine + "\","
                + line + "}]}";
    }

    private Reply reverseNote(Company c, String note) {
        return maker(c, postJson(NOTES + "/" + note + "/reverse", reversalBody(REVERSAL_DAY)));
    }

    private String cashAccount(Company c) {
        return make(
                c,
                "/api/cash-accounts",
                "{\"code\":\"TM\",\"name\":\"Quỹ\",\"kind\":\"CASH\",\"ledgerAccountCode\":\"111\",\"orgUnitId\":\""
                        + c.org() + "\"}");
    }

    private static String refund(Company c, String cash, String amount, @Nullable String note) {
        return money(
                c,
                cash,
                "\"kind\":\"SUPPLIER_REFUND\",\"supplierId\":\"" + c.supplier() + "\",\"payerName\":\"NCC\"",
                amount,
                "SUPPLIER_CREDIT_NOTE",
                note);
    }

    private static String money(
            Company c, String cash, String partner, String amount, String settleType, @Nullable String settled) {
        return "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"cashAccountId\":\"" + cash + "\","
                + partner + ",\"amount\":\"" + amount + "\",\"description\":\"Tiền\",\"lines\":["
                + (settled == null
                        ? ""
                        : "{\"settleDocType\":\"" + settleType + "\",\"settleDocId\":\"" + settled + "\",\"amount\":\""
                                + amount + "\"}")
                + "]}";
    }

    private int state(Company c, String state) {
        return maker(c, get("/api/receipt-lines?supplierId=" + c.supplier() + "&state=" + state))
                .body()
                .path("items")
                .size();
    }

    private long openItems(Company c) {
        return count(c, "select count(*) from acc.open_item where open_amount <> 0");
    }

    /** Tồn kho khớp sổ cái, báo cáo lãi gộp khớp 632 và không còn sự kiện lỗi. */
    private void assertMatches(Company c, String cogs) {
        // Báo cáo giữ kết quả 15 giây theo tham số, nên mỗi lần hỏi một khoảng ngày khác.
        int month = 1 + reportCalls++ % 6;
        assertInventoryMatchesLedger(c);
        JsonNode cost = maker(c, get("/api/reports/sales/reconciliation?from=2026-0" + month + "-01&to=2026-06-30"))
                .body()
                .path("cost");
        assertThat(cost.path("ledger").asString("")).as(cost.toString()).isEqualTo(cogs);
        assertThat(cost.path("difference").asString("")).as(cost.toString()).isEqualTo("0");
        assertThat(count(c, "select count(*) from acc.posting_event where status <> 'POSTED'"))
                .isZero();
    }
}
