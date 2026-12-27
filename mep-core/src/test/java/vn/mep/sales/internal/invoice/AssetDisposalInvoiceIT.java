package vn.mep.sales.internal.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.masterdata.VatCategory;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hóa đơn gắn vào chứng từ ghi giảm tài sản và cách trình bày B02, B03 (ADR 0070), đi từ hóa đơn thật; số lấy từ
 * {@code docs/phases/bo-sung/data/README.md}, tình huống 29 và 30. Đỏ thì xem lại phép tính, không sửa số.
 */
@MepWorkerIntegrationTest
class AssetDisposalInvoiceIT extends InvoiceReplacementTestSupport {

    private static final String DISPOSALS = "/api/asset-disposals";
    private static final String REFUSED = "MEP-ACC-DISPOSAL-INVOICE-INVALID";
    private static final LocalDate JULY = LocalDate.of(2026, 7, 5);
    private static final String[] ACCOUNTANT = {
        "accounting.asset-acquisition:create",
        "accounting.asset-acquisition:approve",
        "accounting.depreciation:create",
        "accounting.depreciation:approve",
        "accounting.asset-disposal:read",
        "accounting.asset-disposal:create",
        "accounting.asset-disposal:approve",
        "accounting.financial-statement:read",
        "purchasing.supplier-invoice:read",
        "purchasing.supplier-invoice:create",
        "purchasing.supplier-invoice:approve",
        "purchasing.price:read",
        "finance.payment:read",
        "finance.payment:create",
        "finance.payment:approve",
        "masterdata.supplier:create",
        "masterdata.supplier:approve"
    };

    @Autowired
    ObjectMapper json;

    private record Sold(Company c, UUID supplier, UUID machine, JsonNode disposal) {

        String path() {
            return DISPOSALS + "/" + disposal.path("id").asString();
        }
    }

    // ---- báo cáo ----

    /** Tình huống 29, rồi hóa đơn bán được thay bằng hóa đơn 150.000.000. */
    @Test
    void theLossOfASoldMachineIsShownNetOnceItsInvoicesAreAttached() throws Exception {
        Sold sold = sold("TSB1");
        Company c = sold.c();
        UUID cash = cash(c);
        JsonNode dismantling = service(sold, "TD-01", "811", "3000000");
        pay(sold, cash, dismantling, "3300000");
        SalesInvoice sale = sale(c, "100000000", DAY, "00000001");
        UUID receipt = received(c, cash, DAY, sale.requireId(), "110000000");

        assertThat(statements(c, "2026-06-01", "2026-06-30"))
                .containsExactly("100000000", "113000000", "-13000000", "110000000", "-3300000", "0");
        assertThat(missing(c)).containsExactly(sold.disposal().path("id").asString());

        attach(sold, "SUPPLIER_INVOICE", dismantling.path("docNo").asString());
        assertThat(missing(c)).as("mới gắn chi phí, còn thiếu hóa đơn bán").hasSize(1);
        JsonNode result = attach(sold, "SALES_INVOICE", sale.getDocNo());
        assertThat(result.path("invoices").size()).isEqualTo(2);
        assertThat(result.path("result").toString())
                .isEqualTo("{\"income\":\"100000000\",\"writtenOff\":\"110000000\",\"cost\":\"3000000\","
                        + "\"profit\":\"-13000000\"}");
        assertThat(missing(c)).isEmpty();
        assertThat(statements(c, "2026-06-01", "2026-06-30"))
                .containsExactly("0", "13000000", "-13000000", "0", "0", "106700000");

        UUID corrected = replaced(
                        c,
                        sale.requireId(),
                        new SalesInvoiceService.ReplacementInput(
                                LATER, null, REASON, null, null, List.of(), List.of(machine("150000000"))),
                        "00000002")
                .requireId();
        assertThat(statements(c, "2026-06-01", "2026-06-30"))
                .as("liên kết theo hóa đơn mới; tiền đã thu theo hóa đơn cũ vẫn ở chỉ tiêu 22")
                .containsExactly("37000000", "0", "37000000", "0", "0", "106700000");
        JsonNode detail = ok(c, c.maker(), get(sold.path()));
        assertThat(detail.path("result").path("income").asString()).isEqualTo("150000000");
        assertThat(detail.path("invoices").get(1).path("currentDocId").asString())
                .isEqualTo(corrected.toString());

        reverseReceipt(c, receipt, LocalDate.of(2026, 6, 25));
        assertThat(statements(c, "2026-06-01", "2026-06-30"))
                .as("phiếu đảo phiếu thu cũng vào chỉ tiêu 22")
                .containsExactly("37000000", "0", "37000000", "0", "0", "-3300000");
    }

    /** Tình huống 30: tháng 6 đã khóa vẫn gắn được hóa đơn tháng 7. */
    @Test
    void anInvoiceOfTheNextMonthLeavesTheClosedMonthUnchanged() throws Exception {
        Sold sold = sold("TSB2");
        Company c = sold.c();
        JsonNode dismantling = service(sold, "TD-02", "811", "3000000");
        attach(sold, "SUPPLIER_INVOICE", dismantling.path("docNo").asString());
        close(c, 6);
        clock.setInstant(Instant.parse("2026-07-10T03:00:00Z"));
        SalesInvoice sale = sale(c, "100000000", JULY, "00000001");
        JsonNode attached = attach(sold, "SALES_INVOICE", sale.getDocNo());

        assertThat(statements(c, "2026-06-01", "2026-06-30").subList(0, 2)).containsExactly("0", "113000000");
        assertThat(statements(c, "2026-07-01", "2026-07-31").subList(0, 2)).containsExactly("100000000", "0");
        assertThat(statements(c, "2026-06-01", "2026-07-31").subList(0, 2)).containsExactly("0", "13000000");

        assertThat(refused(c, removal(sold, attached.path("invoices").get(0))))
                .as("hóa đơn của tháng đã khóa")
                .isEqualTo("MEP-ACC-PERIOD-NOT-OPEN");
        ok(c, c.maker(), removal(sold, attached.path("invoices").get(1)));
        assertThat(missing(c)).hasSize(1);
        close(c, 7);
        assertThat(refused(c, attachment(sold, "SALES_INVOICE", sale.getDocNo())))
                .isEqualTo("MEP-ACC-PERIOD-NOT-OPEN");
    }

    /** Tiền có trước ngày hóa đơn giữ chỗ cũ; hóa đơn chi phí có cả dòng khác 811 cũng vậy. */
    @Test
    void earlierMoneyAndMixedCostInvoicesStayWhereTheyWere() throws Exception {
        Sold sold = sold("TSB3");
        Company c = sold.c();
        UUID cash = cash(c);
        SalesInvoice sale = sale(c, "100000000", LATER, "00000001");
        received(c, cash, DAY, sale.requireId(), "50000000");
        received(c, cash, LATER, sale.requireId(), "60000000");
        attach(sold, "SALES_INVOICE", sale.getDocNo());
        JsonNode mixed =
                invoice(sold, "TD-03", line("811", c.org(), "2000000") + "," + line("6427", c.org(), "1000000"));
        pay(sold, cash, mixed, "3300000");
        attach(sold, "SUPPLIER_INVOICE", mixed.path("docNo").asString());

        assertThat(statements(c, "2026-06-01", "2026-06-30"))
                .containsExactly("0", "12000000", "-12000000", "50000000", "-3300000", "60000000");
    }

    // ---- gắn và gỡ ----

    @Test
    void onlyABookedInvoiceOfTheRightAccountIsAttachedAndOnlyOnce() throws Exception {
        Sold sold = sold("TSB4");
        Company c = sold.c();
        Delivered delivered = delivered(c, "1", "1000000");
        SalesInvoice goods = approved(c, delivered.line(), "1");
        result(goods.getEinvoiceJobId(), issued("00000009"));
        processor.processBatch();
        assertThat(refused(c, attachment(sold, "SALES_INVOICE", goods.getDocNo())))
                .as("hóa đơn bán hàng không có dòng 711")
                .isEqualTo(REFUSED);
        JsonNode repair = service(sold, "SC-01", "6427", "1000000");
        assertThat(refused(
                        c,
                        attachment(
                                sold, "SUPPLIER_INVOICE", repair.path("docNo").asString())))
                .as("hóa đơn dịch vụ không có dòng 811")
                .isEqualTo(REFUSED);

        UUID waiting = income(c, "100000000");
        submit(c, waiting);
        String docNo = approve(c, waiting).getDocNo();
        assertThat(refused(c, attachment(sold, "SALES_INVOICE", docNo)))
                .as("chưa phát hành nên chưa ghi sổ")
                .isEqualTo(REFUSED);
        result(load(c, waiting).getEinvoiceJobId(), issued("00000010"));
        processor.processBatch();
        attach(sold, "SALES_INVOICE", docNo);
        assertThat(refused(c, attachment(sold, "SALES_INVOICE", docNo))).isEqualTo(REFUSED);
        assertThat(refused(c, attachment(sold, "SALES_INVOICE", "HDB-2026-999999")))
                .isEqualTo(REFUSED);

        // Hóa đơn thay thế thuộc cùng chuỗi nên không gắn vào lần ghi giảm khác được.
        SalesInvoice corrected = replaced(
                c,
                waiting,
                new SalesInvoiceService.ReplacementInput(
                        LATER, null, REASON, null, null, List.of(), List.of(machine("90000000"))),
                "00000011");
        Sold second = disposed(c, sold.supplier(), "M2");
        assertThat(refused(c, attachment(second, "SALES_INVOICE", corrected.getDocNo())))
                .isEqualTo(REFUSED);
        assertThat(refused(c, attachment(second, "SALES_INVOICE", docNo)))
                .as("hóa đơn đã bị thay thế")
                .isEqualTo(REFUSED);

        JsonNode link = ok(c, c.maker(), get(sold.path())).path("invoices").get(0);
        ok(c, c.maker(), removal(sold, link));
        assertThat(refused(c, removal(sold, link))).as("đã gỡ rồi").isEqualTo(REFUSED);
        attach(second, "SALES_INVOICE", corrected.getDocNo());

        Company other = company("TSB5");
        assertThat(refused(other, get(sold.path()))).isEqualTo("MEP-API-NOT-FOUND");
        assertThat(refused(other, attachment(sold, "SALES_INVOICE", docNo))).isEqualTo("MEP-API-NOT-FOUND");
        assertThat(count(other, "select count(*) from acc.asset_disposal_invoice where id <> :id", UUID.randomUUID()))
                .isZero();
        assertThat(status(
                        c,
                        UUID.randomUUID(),
                        attachment(sold, "SALES_INVOICE", docNo),
                        "accounting.asset-disposal:read"))
                .isEqualTo(403);
    }

    /** Còn hóa đơn đang gắn thì chưa đảo được; hóa đơn mua đã bị đảo không còn chặn. */
    @Test
    void anAttachedInvoiceBlocksTheReversalUntilItIsRemovedOrReversed() throws Exception {
        Sold sold = sold("TSB6");
        Company c = sold.c();
        SalesInvoice sale = sale(c, "100000000", DAY, "00000001");
        JsonNode dismantling = service(sold, "TD-06", "811", "3000000");
        JsonNode cost =
                attach(sold, "SUPPLIER_INVOICE", dismantling.path("docNo").asString());
        String body = "{\"docDate\":\"2026-06-25\",\"reason\":\"Lập nhầm chứng từ ghi giảm\"}";
        assertThat(refused(c, postJson(sold.path() + "/reverse", body))).isEqualTo("MEP-ACC-NOT-REVERSIBLE");

        String invoicePath = "/api/supplier-invoices/" + dismantling.path("id").asString();
        JsonNode reversal = ok(
                c,
                c.maker(),
                postJson(invoicePath + "/reverse", "{\"docDate\":\"2026-06-25\",\"reason\":\"Nhà cung cấp lập sai\"}"));
        posted(c, "/api/supplier-invoices", reversal);
        processor.processBatch();
        JsonNode detail = ok(c, c.maker(), get(sold.path()));
        assertThat(detail.path("invoices").get(0).path("reversed").asBoolean()).isTrue();
        assertThat(detail.path("result").path("cost").asString()).isEqualTo("0");
        assertThat(cost.path("result").path("cost").asString()).isEqualTo("3000000");

        // Phiếu đảo đã trình mà có người gắn hóa đơn bán: duyệt phải thấy hóa đơn đó.
        JsonNode draft = ok(c, c.maker(), postJson(sold.path() + "/reverse", body));
        String path = DISPOSALS + "/" + draft.path("id").asString();
        JsonNode submitted = ok(c, c.maker(), postJson(path + "/submit", "{}"));
        JsonNode attached = attach(sold, "SALES_INVOICE", sale.getDocNo());
        assertThat(code(c, c.approver(), approval(path, submitted))).isEqualTo("MEP-ACC-NOT-REVERSIBLE");
        ok(c, c.maker(), removal(sold, attached.path("invoices").get(1)));
        assertThat(ok(c, c.approver(), approval(path, submitted)).path("status").asString())
                .isEqualTo("POSTED");
        assertThat(refused(c, attachment(sold, "SALES_INVOICE", sale.getDocNo())))
                .as("lần ghi giảm đã bị đảo")
                .isEqualTo(REFUSED);
        assertThat(missing(c)).isEmpty();
        assertThat(ok(c, c.maker(), get(path)).path("result").isNull()).isTrue();
    }

    // ---- dữ liệu ----

    /** Tình huống 23: máy 120.000.000, khấu hao tới tháng 5, nhượng bán ngày 10/06; giá trị còn lại 110.000.000. */
    private Sold sold(String code) throws Exception {
        Company c = rich(code);
        JsonNode draft = ok(
                c,
                c.maker(),
                postJson(
                        "/api/suppliers",
                        "{\"code\":\"" + code + "-NCC\",\"name\":\"Công ty máy móc\",\"paymentTermDays\":30}"));
        String supplier = draft.path("id").asString();
        ok(
                c,
                c.approver(),
                postJson("/api/suppliers/" + supplier + "/approve", "{}").header("If-Match", "\"0\""));
        return disposed(c, UUID.fromString(supplier), "M1");
    }

    private Sold disposed(Company c, UUID supplier, String card) throws Exception {
        boolean first = card.equals("M1");
        String acquired = first ? "2026-01-15" : "2026-06-02";
        String base = "/api/asset-acquisitions";
        JsonNode acquisition = posted(
                c,
                base,
                ok(
                        c,
                        c.maker(),
                        postJson(
                                base,
                                "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + acquired + "\",\"supplierId\":\""
                                        + supplier + "\",\"assetCode\":\"" + card
                                        + "\",\"assetName\":\"Máy\",\"assetOrgUnitId\":\"" + c.org()
                                        + "\",\"assetAccount\":\"211\",\"accumulatedAccount\":\"2141\","
                                        + "\"expenseAccount\":\"6274\",\"cost\":\"120000000\",\"vatAmount\":\"0\","
                                        + "\"usefulLifeMonths\":60,\"inServiceDate\":\"" + acquired
                                        + "\",\"description\":\"Mua máy\"}")));
        if (first) {
            String runs = "/api/depreciation-runs";
            posted(
                    c,
                    runs,
                    ok(c, c.maker(), postJson(runs, "{\"orgUnitId\":\"" + c.org() + "\",\"year\":2026,\"month\":5}")));
        }
        UUID machine = inTenant(
                c,
                () -> jdbc.sql("select id from acc.fixed_asset where acquisition_id = :id")
                        .param("id", UUID.fromString(acquisition.path("id").asString()))
                        .query(UUID.class)
                        .single());
        JsonNode disposal = posted(
                c,
                DISPOSALS,
                ok(
                        c,
                        c.maker(),
                        postJson(
                                DISPOSALS,
                                "{\"orgUnitId\":\"" + c.org()
                                        + "\",\"docDate\":\"2026-06-10\",\"kind\":\"SALE\",\"reason\":\"Thay máy mới\","
                                        + "\"minutesNo\":\"BB-01\",\"minutesDate\":\"2026-06-10\",\"lines\":["
                                        + "{\"fixedAssetId\":\"" + machine + "\"}]}")));
        return new Sold(c, supplier, machine, disposal);
    }

    private static IncomeLines.Input machine(String price) {
        return new IncomeLines.Input(
                "Máy cũ", "Cái", BigDecimal.ONE, new BigDecimal(price), VatCategory.STANDARD, null);
    }

    private UUID income(Company c, String price) {
        return as(
                        c,
                        c.maker(),
                        () -> invoices.create(new SalesInvoiceService.InvoiceContent(
                                InvoiceKind.OTHER_INCOME,
                                c.org(),
                                DAY,
                                c.customer(),
                                "Bán máy cũ",
                                List.of(),
                                List.of(machine(price)))),
                        INVOICING)
                .requireId();
    }

    /** Hóa đơn bán máy đã phát hành ngày {@code day} và ghi sổ. */
    private SalesInvoice sale(Company c, String price, LocalDate day, String number) throws Exception {
        UUID id = income(c, price);
        submit(c, id);
        result(approve(c, id).getEinvoiceJobId(), issued(number, day));
        processor.processBatch();
        return load(c, id);
    }

    private static String line(String account, UUID org, String amount) {
        return "{\"description\":\"Tháo dỡ máy\",\"expenseAccount\":\"" + account + "\",\"expenseOrgUnitId\":\"" + org
                + "\",\"amount\":\"" + amount + "\",\"vatCategory\":\"STANDARD\"}";
    }

    private JsonNode service(Sold sold, String number, String account, String amount) throws Exception {
        return invoice(sold, number, line(account, sold.c().org(), amount));
    }

    private JsonNode invoice(Sold sold, String number, String lines) throws Exception {
        Company c = sold.c();
        String base = "/api/supplier-invoices";
        JsonNode approved = posted(
                c,
                base,
                ok(
                        c,
                        c.maker(),
                        postJson(
                                base,
                                "{\"kind\":\"SERVICE\",\"orgUnitId\":\"" + c.org()
                                        + "\",\"docDate\":\"2026-06-12\",\"supplierId\":\"" + sold.supplier()
                                        + "\",\"invoiceNo\":\"" + number
                                        + "\",\"invoiceDate\":\"2026-06-12\",\"description\":\"Thanh lý máy\","
                                        + "\"serviceLines\":[" + lines + "]}")));
        processor.processBatch();
        return approved;
    }

    private void pay(Sold sold, UUID cash, JsonNode invoice, String amount) throws Exception {
        Company c = sold.c();
        String base = "/api/payments";
        posted(
                c,
                base,
                ok(
                        c,
                        c.maker(),
                        postJson(
                                base,
                                "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"cashAccountId\":\""
                                        + cash + "\",\"supplierId\":\"" + sold.supplier()
                                        + "\",\"payeeName\":\"Người nhận\",\"amount\":\"" + amount
                                        + "\",\"description\":\"Trả tiền tháo dỡ\",\"lines\":[{\"settleDocType\":"
                                        + "\"SUPPLIER_INVOICE\",\"settleDocId\":\""
                                        + invoice.path("id").asString() + "\",\"amount\":\"" + amount + "\"}]}")));
        processor.processBatch();
    }

    /** Khóa thẳng một tháng: test này xét luật của kỳ đã khóa, không xét điều kiện khóa kỳ. */
    private void close(Company c, int month) {
        update(
                c,
                "update acc.fiscal_period set status = 'CLOSED', closed_at = now(), closed_by = :id where period_no = "
                        + month,
                c.approver());
    }

    // ---- lệnh ----

    private static MockHttpServletRequestBuilder attachment(Sold sold, String type, String docNo) {
        return postJson(sold.path() + "/invoices", "{\"docType\":\"" + type + "\",\"docNo\":\"" + docNo + "\"}");
    }

    private static MockHttpServletRequestBuilder removal(Sold sold, JsonNode link) {
        return postJson(
                sold.path() + "/invoices/" + link.path("linkId").asString() + "/remove",
                "{\"reason\":\"Gắn nhầm hóa đơn của máy khác\"}");
    }

    private JsonNode attach(Sold sold, String type, String docNo) throws Exception {
        return ok(sold.c(), sold.c().maker(), attachment(sold, type, docNo));
    }

    private List<String> missing(Company c) throws Exception {
        JsonNode page = ok(c, c.maker(), get(DISPOSALS + "?from=2026-01-01&to=2026-12-31&missingInvoice=true"));
        return StreamSupport.stream(page.path("items").spliterator(), false)
                .map(row -> row.path("id").asString())
                .toList();
    }

    /** B02 chỉ tiêu 31, 32, 40 rồi B03 chỉ tiêu 01, 02, 22. */
    private List<String> statements(Company c, String from, String to) throws Exception {
        List<String> values = new java.util.ArrayList<>();
        for (String[] form : new String[][] {{"B02", "31", "32", "40"}, {"B03", "01", "02", "22"}}) {
            JsonNode lines = ok(
                            c, c.maker(), get("/api/financial-statements/" + form[0] + "?from=" + from + "&to=" + to))
                    .path("lines");
            for (int i = 1; i < form.length; i++) {
                String code = form[i];
                values.add(StreamSupport.stream(lines.spliterator(), false)
                        .filter(row -> row.path("code").asString().equals(code))
                        .findFirst()
                        .orElseThrow()
                        .path("current")
                        .asString());
            }
        }
        return values;
    }

    /** Trình rồi duyệt bằng người khác. */
    private JsonNode posted(Company c, String base, JsonNode draft) throws Exception {
        String path = base + "/" + draft.path("id").asString();
        return ok(c, c.approver(), approval(path, ok(c, c.maker(), postJson(path + "/submit", "{}"))));
    }

    private static MockHttpServletRequestBuilder approval(String path, JsonNode current) {
        return postJson(path + "/approve", "{}")
                .header("If-Match", "\"" + current.path("version").asString() + "\"");
    }

    private JsonNode ok(Company c, UUID user, MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = perform(c, user, request, ACCOUNTANT);
        String body = result.getResponse().getContentAsString();
        assertThat(result.getResponse().getStatus()).as(body).isBetween(200, 299);
        return json.readTree(body);
    }

    private String refused(Company c, MockHttpServletRequestBuilder request) throws Exception {
        return code(c, c.maker(), request);
    }

    private String code(Company c, UUID user, MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(perform(c, user, request, ACCOUNTANT).getResponse().getContentAsString())
                .path("code")
                .asString();
    }

    private int status(Company c, UUID user, MockHttpServletRequestBuilder request, String... permissions)
            throws Exception {
        return perform(c, user, request, permissions).getResponse().getStatus();
    }

    private MvcResult perform(Company c, UUID user, MockHttpServletRequestBuilder request, String... permissions)
            throws Exception {
        return mvc.perform(request.with(authentication(TestPrincipals.user(c.tenant(), user, permissions))))
                .andReturn();
    }
}
