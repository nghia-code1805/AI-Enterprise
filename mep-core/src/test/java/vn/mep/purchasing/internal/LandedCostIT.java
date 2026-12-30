package vn.mep.purchasing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.purchasing.PurchasingApi;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chi phí mua hàng trên hóa đơn dịch vụ (ADR 0068, bổ sung lát 2 mục 7) qua API thật, theo số tính tay ở {@code
 * docs/phases/bo-sung/data/README.md} mục 13: đỏ thì xem lại chương trình, không sửa số cho khớp.
 */
class LandedCostIT extends PurchasingApiScenario {

    @Autowired
    PurchasingApi purchasing;

    private int reportCalls;

    @ParameterizedTest
    @ValueSource(strings = {"MOVING_AVERAGE", "FIFO"})
    void freightIsSplitByValueIntoStockAndCostOfGoodsSoldAndReversedByWhatIsLeft(String method) {
        Company a = company();
        useCosting(a, method);
        Company b = withItem(a, "SON", a.uom());
        String first = received(a, "100", "10000");
        String second = received(b, "50", "40000");
        consume(a, "60");
        assertBalances(a, "152 2400000", "642 600000", "632 0", "3388 -3000000");

        Reply byQuantity = maker(a, postJson(INVOICES, freight(a, "VC-1", "300000", "QUANTITY", first, second)));
        assertThat(amounts(byQuantity)).containsExactly("200000", "100000");
        Reply byValue = maker(a, postJson(INVOICES, freight(a, "VC-2", "300000", null, first, second)));
        assertThat(amounts(byValue)).containsExactly("100000", "200000");

        String invoice = byValue.text("id");
        settle(a, INVOICES, invoice, "APPROVED");
        assertThat(entry(a, "SUPPLIER_INVOICE", invoice))
                .containsExactlyInAnyOrder("152 240000", "632 60000", "1331 30000", "331 -330000");
        assertBalances(a, "152 2640000", "632 60000", "1331 30000", "331 -330000");
        JsonNode parts = maker(a, get(INVOICES + "/" + invoice))
                .body()
                .path("serviceLines")
                .get(0)
                .path("allocations");
        assertThat(parts.get(0).path("stockAdjustment").asString("")).isEqualTo("40000");
        assertThat(parts.get(0).path("issuedAdjustment").asString("")).isEqualTo("60000");
        assertThat(parts.get(0).path("purchaseOrderId").asString("")).hasSize(36);
        assertMatches(a, "60000");

        consume(b, "30");
        assertBalances(a, "152 1320000", "642 1920000");
        String reversal = make(a, INVOICES + "/" + invoice + "/reverse", reversalBody(REVERSAL_DAY));
        settle(a, INVOICES, reversal, "APPROVED");
        assertThat(entry(a, "SUPPLIER_INVOICE", reversal))
                .containsExactlyInAnyOrder("152 -240000", "632 -60000", "1331 -30000", "331 330000");
        assertThat(entry(a, "PURCHASE_REVALUATION", reversal)).containsExactlyInAnyOrder("152 120000", "632 -120000");
        // A còn 40 cái = 400.000, B còn 20 cái = 800.000.
        assertBalances(a, "152 1200000", "632 -120000", "1331 0", "331 0");
        assertMatches(a, "-120000");
        assertNoIntegrityIssue(a);
    }

    @Test
    void anInvoiceMayHoldExpensesAndLandedCostAndEveryDongIsAllocated() {
        Company c = company();
        String[] receipts = {received(c, "1", "10000"), received(c, "1", "10000"), received(c, "1", "10000")};
        String body = freight(c, "VC-1", "100000", null, receipts)
                .replace(
                        "\"serviceLines\":[",
                        "\"serviceLines\":[{\"description\":\"Sửa máy\",\"expenseAccount\":\"6277\",\"expenseOrgUnitId\":\""
                                + c.workshop() + "\",\"amount\":\"500000\",\"vatCategory\":\"STANDARD\"},");
        Reply draft = maker(c, postJson(INVOICES, body));
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        JsonNode lines = draft.body().path("serviceLines");
        assertThat(lines.get(0).path("purpose").asString("")).isEqualTo("EXPENSE");
        assertThat(lines.get(0).path("allocations")).isEmpty();
        assertThat(lines.get(1).path("basis").asString("")).isEqualTo("VALUE");
        assertThat(amounts(draft)).containsExactly("33334", "33333", "33333");
        settle(c, INVOICES, draft.text("id"), "APPROVED");
        assertBalances(c, "627 500000", "152 130000", "632 0", "1331 60000", "331 -660000");
        assertMatches(c, "0");

        JsonNode page = maker(c, get("/api/receipt-lines?purchaseOrderId=" + orderOf(c, receipts[0])))
                .body()
                .path("items");
        assertThat(page).hasSize(1);
        assertThat(page.get(0).path("landedCostAmount").asString("")).isEqualTo("33334");
        assertThat(maker(c, get("/api/receipt-lines")).status()).isEqualTo(400);
        assertNoIntegrityIssue(c);
    }

    @Test
    void goodsSentBackDoNotCarryFreightAndTheLineIsNotAMaintenanceService() {
        Company c = company();
        String half = received(c, "100", "10000");
        String whole = received(c, "50", "10000");
        String gone = received(c, "5", "10000");
        sendBack(c, half, "50");
        sendBack(c, gone, "5");
        assertRejected(c, freight(c, "VC-1", "90000", null, half, whole, gone), "đã trả hết");
        Reply draft = maker(c, postJson(INVOICES, freight(c, "VC-1", "90000", null, half, whole)));
        assertThat(amounts(draft)).as("mỗi lần nhận còn giữ 50 cái").containsExactly("45000", "45000");
        settle(c, INVOICES, draft.text("id"), "APPROVED");
        assertBalances(c, "152 1090000", "632 0", "331 -99000");
        assertMatches(c, "0");
        String docNo = maker(c, get(INVOICES + "/" + draft.text("id"))).text("docNo");
        assertThat(inTenant(c, () -> purchasing.serviceInvoiceLine(docNo, 1)))
                .as("chi phí đã vào giá hàng, không tính lần nữa vào phiếu bảo trì")
                .isEmpty();
    }

    @Test
    void wrongAllocationsAreRejected() {
        Company c = company();
        String line = received(c, "10", "10000");
        String kilo = received(withItem(c, "KEO", uom(c, "KG")), "5", "10000");
        assertRejected(c, freight(c, "VC-1", "1000", "QUANTITY", line, kilo), "cùng đơn vị cơ sở");
        assertRejected(c, freight(c, "VC-1", "1000", null, line, line), "đã có ở phần khác");
        assertRejected(c, freight(c, "VC-1", "1000", null, UUID.randomUUID().toString()), "Không có dòng nhận hàng");
        assertRejected(c, freight(c, "VC-1", "1000", null), "ít nhất một lần nhận");
        assertRejected(c, freight(c, "VC-1", "1", null, line, kilo), "lớn hơn 0");
        String entered = freight(c, "VC-1", "1000", null, line, kilo);
        assertRejected(c, entered.replace(kilo + "\"}", kilo + "\",\"amount\":\"400\"}"), "hoặc để trống mọi phần");
        String both = entered.replace(line + "\"}", line + "\",\"amount\":\"600\"}");
        assertRejected(c, both.replace(kilo + "\"}", kilo + "\",\"amount\":\"300\"}"), "Tổng các phần là 900");
        assertRejected(
                c, entered.replace("\"purpose\"", "\"expenseAccount\":\"6277\",\"purpose\""), "không có tài khoản");
        assertRejected(c, entered.replace("LANDED_COST", "EXPENSE"), "Chỉ dòng chi phí mua hàng");
        Reply right = maker(c, postJson(INVOICES, both.replace(kilo + "\"}", kilo + "\",\"amount\":\"400\"}")));
        assertThat(amounts(right)).containsExactly("600", "400");

        Company other = company();
        assertRejected(other, freight(other, "VC-1", "1000", null, line), "Không có dòng nhận hàng");
        Reply hidden = call(
                TestPrincipals.user(c.tenant(), UUID.randomUUID(), "purchasing.supplier-invoice:read"),
                get(INVOICES + "/" + right.text("id")));
        assertThat(hidden.body()
                        .path("serviceLines")
                        .get(0)
                        .path("allocations")
                        .get(0)
                        .path("amount")
                        .isNull())
                .as("thiếu quyền xem giá mua")
                .isTrue();
    }

    @Test
    void aReceiptThatCarriesLandedCostIsReversedOnlyAfterTheFreightInvoice() {
        Company c = company();
        String line = received(c, "10", "10000");
        String freight = post(c, INVOICES, freight(c, "VC-1", "50000", null, line));
        String receipt = inTenant(
                c,
                () -> jdbc.sql("select stock_move_id from pur.receipt_line")
                        .query(UUID.class)
                        .single()
                        .toString());
        String reversal = submitted(c, MOVES + "/" + receipt + "/reverse", "{\"note\":\"Nhập nhầm\"}");
        String path = MOVES + "/" + reversal;
        assertThat(checker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)))
                        .code())
                .isEqualTo("MEP-PUR-RECEIPT-IN-USE");
        settle(c, INVOICES, make(c, INVOICES + "/" + freight + "/reverse", reversalBody(REVERSAL_DAY)), "APPROVED");
        approve(c, MOVES, reversal, "POSTED");
        processor.processBatch();
        assertBalances(c, "152 0", "3388 0", "632 0", "1331 0", "331 0");
        assertRejected(c, freight(c, "VC-2", "50000", null, line), "đã bị đảo");
    }

    @Test
    void onlyOneOfAReceiptReversalAndAFreightInvoiceGoesThrough() {
        Company c = company();
        String line = received(c, "10", "10000");
        String receipt = inTenant(
                c,
                () -> jdbc.sql("select stock_move_id from pur.receipt_line")
                        .query(UUID.class)
                        .single()
                        .toString());
        String reversal = submitted(c, MOVES + "/" + receipt + "/reverse", "{\"note\":\"Nhập nhầm\"}");
        String freight = submitted(c, INVOICES, freight(c, "VC-1", "50000", null, line));
        List<String> paths = List.of(MOVES + "/" + reversal, INVOICES + "/" + freight);
        AtomicInteger next = new AtomicInteger();
        List<Integer> statuses = Concurrency.runTogether(2, Duration.ofSeconds(60), () -> {
                    String path = paths.get(next.getAndIncrement());
                    return checker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)));
                })
                .stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()).status())
                .toList();
        assertThat(statuses).hasSize(2).containsOnlyOnce(200);
        processor.processBatch();
        assertMatchesInventory(c);
    }

    // ---- bước dùng chung

    private void assertRejected(Company c, String body, String reason) {
        Reply reply = maker(c, postJson(INVOICES, body));
        assertThat(reply.code()).as(reply.body().toString()).isEqualTo("MEP-PUR-INVOICE-INVALID");
        assertThat(reply.body().path("errors").toString()).contains(reason);
    }

    private static List<String> amounts(Reply invoice) {
        assertThat(invoice.status()).as(invoice.body().toString()).isEqualTo(201);
        List<String> amounts = new ArrayList<>();
        for (JsonNode line : invoice.body().path("serviceLines")) {
            for (JsonNode part : line.path("allocations")) {
                amounts.add(part.path("amount").asString(""));
            }
        }
        return amounts;
    }

    private static String freight(
            Company c, String number, String amount, @Nullable String basis, String... receiptLines) {
        List<String> parts = new ArrayList<>();
        for (String line : receiptLines) {
            parts.add("{\"receiptLineId\":\"" + line + "\"}");
        }
        return invoice(
                c,
                "SERVICE",
                number,
                "\"serviceLines\":[{\"description\":\"Vận chuyển\",\"purpose\":\"LANDED_COST\","
                        + (basis == null ? "" : "\"basis\":\"" + basis + "\",") + "\"allocations\":["
                        + String.join(",", parts) + "],\"amount\":\"" + amount + "\",\"vatCategory\":\"STANDARD\"}]");
    }

    /** Nhận đủ một đơn mua mới; trả id dòng nhận hàng vừa thêm. */
    private String received(Company c, String quantity, String price) {
        String move = receive(c, quantity, price);
        return inTenant(
                c,
                () -> jdbc.sql("select id from pur.receipt_line where stock_move_id = :move")
                        .param("move", UUID.fromString(move))
                        .query(UUID.class)
                        .single()
                        .toString());
    }

    private void sendBack(Company c, String receiptLine, String quantity) {
        settle(
                c,
                MOVES,
                make(
                        c,
                        MOVES + "/from-source",
                        "{\"sourceDocType\":\"PURCHASE_ORDER\",\"sourceDocId\":\"" + orderOf(c, receiptLine)
                                + "\",\"moveType\":\"PURCHASE_RETURN\",\"docDate\":\"" + DAY
                                + "\",\"lines\":[{\"sourceLineId\":\"" + receiptLine + "\",\"quantity\":\"" + quantity
                                + "\"}]}"),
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

    private UUID uom(Company c, String code) {
        return AsTenantUser.callAsUser(
                c.tenant(), UUID.randomUUID(), () -> uoms.create(code, code, 3).requireId(), MASTER);
    }

    private Company withItem(Company c, String code, UUID uom) {
        UUID item = AsTenantUser.callAsUser(
                c.tenant(),
                UUID.randomUUID(),
                () -> items.create(code, code, ItemType.RAW_MATERIAL, null, uom, ItemTracking.NONE, false, null)
                        .requireId(),
                MASTER);
        return new Company(
                c.tenant(), c.org(), c.workshop(), uom, item, c.warehouse(), c.supplier(), c.maker(), c.checker());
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

    private void assertMatchesInventory(Company c) {
        assertInventoryMatchesLedger(c);
        assertThat(count(c, "select count(*) from acc.posting_event where status <> 'POSTED'"))
                .isZero();
    }

    private void assertMatches(Company c, String cogs) {
        assertMatchesInventory(c);
        // Báo cáo giữ kết quả 15 giây theo tham số, nên mỗi lần hỏi một khoảng ngày khác.
        int month = 1 + reportCalls++ % 6;
        JsonNode cost = maker(c, get("/api/reports/sales/reconciliation?from=2026-0" + month + "-01&to=2026-06-30"))
                .body()
                .path("cost");
        assertThat(cost.path("ledger").asString("")).as(cost.toString()).isEqualTo(cogs);
        assertThat(cost.path("difference").asString("")).as(cost.toString()).isEqualTo("0");
    }
}
