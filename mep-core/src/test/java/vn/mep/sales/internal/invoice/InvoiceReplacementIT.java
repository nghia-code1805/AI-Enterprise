package vn.mep.sales.internal.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.openitem.OpenItemBook;
import vn.mep.accounting.internal.openitem.OpenItemService;
import vn.mep.accounting.internal.posting.PostingEventService;
import vn.mep.finance.internal.payment.Payment;
import vn.mep.finance.internal.payment.PaymentKind;
import vn.mep.finance.internal.payment.PaymentService;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.internal.partner.PartnerIdentityChange;
import vn.mep.masterdata.internal.partner.PartnerIdentityChangeService;
import vn.mep.masterdata.internal.partner.PartnerKind;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.returns.SalesReturn;
import vn.mep.sales.internal.returns.SalesReturnKind;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.StubIntegrationGateway;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hóa đơn thay thế (đợt bổ sung lát 3b, ADR 0069), số tính tay ở {@code docs/phases/bo-sung/data} tình huống 17–20 và 22 (tháng 1, 2 của
 * số tính tay là tháng 6, 7 ở đây): đảo hóa đơn cũ và ghi hóa đơn mới ở ngày hóa đơn mới, tiền đã thu theo sang hóa đơn mới dù sự kiện vào
 * sổ theo thứ tự nào, báo cáo doanh thu vẫn khớp sổ cái.
 */
@MepWorkerIntegrationTest
class InvoiceReplacementIT extends InvoiceReplacementTestSupport {

    private static final LocalDate PAID = LocalDate.of(2026, 6, 17);
    private static final LocalDate NEXT_MONTH = LocalDate.of(2026, 7, 5);

    @Autowired
    OpenItemService openItems;

    @Autowired
    PostingEventService postingEvents;

    @Autowired
    PaymentService payments;

    @Autowired
    PartnerIdentityChangeService identityChanges;

    @Autowired
    ObjectMapper json;

    /** Tình huống 17, rồi 20, rồi đảo phiếu thu T1. */
    @Test
    void theReplacementTakesOverThePaymentsHoweverManyTimesTheInvoiceIsReplaced() throws Exception {
        Company c = rich("TT1");
        Delivered delivered = delivered(c, "100", "1000000");
        UUID h1 = posted(c, delivered.line(), "100", "00000001").requireId();
        UUID cash = cash(c);
        UUID t2 = receiptDraft(c, cash, NEXT_MONTH, h1, "55500000");
        UUID t1 = received(c, cash, PAID, h1, "60000000");
        assertThat(open(c, h1)).isEqualTo("50000000");

        SalesInvoice r1 =
                replaced(c, h1, correction(LATER, delivered.line(), "1100000", VatCategory.STANDARD), "00000002");
        UUID r1Id = r1.requireId();
        assertThat(r1.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(entriesOf(c, r1Id, true))
                .containsExactlyInAnyOrder("511 100000000", "33311 10000000", "131 -110000000");
        assertThat(entriesOf(c, r1Id, false))
                .containsExactlyInAnyOrder("131 121000000", "511 -110000000", "33311 -11000000");
        assertThat(List.of(open(c, h1), open(c, r1Id), open(c, t1), receivable(c)))
                .containsExactly("0", "61000000", "0", "61000000");
        assertThat(r1.getDueDate()).as("giữ hạn thu của hóa đơn cũ").isEqualTo(DAY.plusDays(30));
        assertThat(invoiced(c, delivered))
                .as("số đã lập hóa đơn không cộng hai lần")
                .isEqualTo("100.0000/100.0000");
        SalesInvoice old = load(c, h1);
        assertThat(old.getReplacementId()).isEqualTo(r1Id);
        assertThat(old.getStatus()).isEqualTo(DocumentStatus.POSTED);

        // Thay lần hai; phiếu thu T2 nêu hóa đơn đầu tiên và vào sổ sau cùng.
        UUID r2 = replaced(
                        c, r1Id, correction(NEXT_MONTH, delivered.line(), "1050000", VatCategory.STANDARD), "00000003")
                .requireId();
        assertThat(List.of(open(c, h1), open(c, r1Id), open(c, r2), receivable(c)))
                .containsExactly("0", "0", "55500000", "55500000");
        receiptPosted(c, t2);
        assertThat(List.of(open(c, h1), open(c, r1Id), open(c, r2), open(c, t2), receivable(c)))
                .containsExactly("0", "0", "0", "0", "0");

        reverseReceipt(c, t1, NEXT_MONTH);
        assertThat(List.of(open(c, h1), open(c, r1Id), open(c, r2), open(c, t1), receivable(c)))
                .as("đảo phiếu thu thì hóa đơn mới nhất mở lại")
                .containsExactly("0", "0", "60000000", "0", "60000000");

        integrityJob.run();
        assertThat(count(
                        c,
                        "select count(*) from plt.document_integrity_issue where document_id <> :id",
                        UUID.randomUUID()))
                .isZero();
    }

    /** SAL-INV-REV vào sổ trước SAL-INV cũng ra đúng một kết quả. */
    @Test
    void theOrderOfTheTwoEventsDoesNotMatter() throws Exception {
        Company c = rich("TT2");
        Delivered delivered = delivered(c, "100", "1000000");
        UUID h1 = posted(c, delivered.line(), "100", "00000001").requireId();
        UUID t1 = received(c, cash(c), PAID, h1, "60000000");
        // Không có quy tắc SAL-INV thì bút toán của hóa đơn mới vào hàng đợi lỗi, còn bút toán đảo thì không tra quy
        // tắc.
        rule(c, "INACTIVE");
        UUID r1 = replaced(c, h1, correction(LATER, delivered.line(), "1100000", VatCategory.STANDARD), "00000002")
                .requireId();
        assertThat(postingEvents(c, r1)).isEqualTo("{SAL-INV=ERROR, SAL-INV-REV=POSTED}");
        assertThat(load(c, r1).getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThat(List.of(open(c, h1), open(c, t1), receivable(c)))
                .as("tiền đã thu chờ hóa đơn mới")
                .containsExactly("0", "-60000000", "-60000000");

        rule(c, "ACTIVE");
        retry(c, r1, "SAL-INV");
        assertThat(load(c, r1).getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(List.of(open(c, h1), open(c, r1), open(c, t1), receivable(c)))
                .containsExactly("0", "61000000", "0", "61000000");
    }

    /** Tình huống 18: khách đã trả đủ, hóa đơn mới nhỏ hơn; phần thừa nằm ở phiếu thu và trả lại được. */
    @Test
    void anOverpaymentStaysOnTheReceiptAndCanBeRefunded() throws Exception {
        Company c = rich("TT3");
        Delivered delivered = delivered(c, "100", "1000000");
        UUID cash = cash(c);
        UUID h1 = posted(c, delivered.line(), "50", "00000001").requireId();
        UUID t1 = received(c, cash, PAID, h1, "55000000");
        UUID rate = replaced(c, h1, correction(LATER, delivered.line(), "1000000", VatCategory.REDUCED), "00000002")
                .requireId();
        assertThat(load(c, rate).getTotalAmount())
                .as("50.000.000 + 5% của dữ liệu test")
                .isEqualByComparingTo("52500000");
        assertThat(List.of(open(c, rate), open(c, t1), receivable(c))).containsExactly("0", "-2500000", "-2500000");

        UUID h2 = posted(c, delivered.line(), "50", "00000003").requireId();
        UUID t2 = received(c, cash, PAID, h2, "55000000");
        UUID price = replaced(c, h2, correction(LATER, delivered.line(), "900000", VatCategory.STANDARD), "00000004")
                .requireId();
        assertThat(List.of(open(c, price), open(c, t2), receivable(c))).containsExactly("0", "-5500000", "-8000000");

        Payment refund = as(
                c,
                c.maker(),
                () -> payments.create(new PaymentService.PaymentContent(
                        c.org(),
                        LATER,
                        cash,
                        PaymentKind.CUSTOMER_REFUND,
                        null,
                        c.customer(),
                        "Người nhận",
                        null,
                        null,
                        new BigDecimal("8000000"),
                        "Trả tiền thừa",
                        List.of(
                                new PaymentService.Allocation("RECEIPT", t1, new BigDecimal("2500000")),
                                new PaymentService.Allocation("RECEIPT", t2, new BigDecimal("5500000"))),
                        null,
                        null,
                        null,
                        List.of())),
                PAYMENTS);
        as(c, c.maker(), () -> payments.submit(refund.requireId(), null), PAYMENTS);
        as(
                c,
                c.approver(),
                () -> payments.approve(refund.requireId(), version(payments.get(refund.requireId())), null, null),
                PAYMENTS);
        processor.processBatch();
        assertThat(List.of(open(c, t1), open(c, t2), receivable(c))).containsExactly("0", "0", "0");
    }

    /** Tình huống 19: tháng cũ giữ nguyên, tháng của hóa đơn mới nhận phần chênh; báo cáo khớp sổ cái. */
    @Test
    void theOldMonthKeepsItsFiguresAndTheReportStillMatchesTheLedger() throws Exception {
        Company c = rich("TT4");
        Delivered delivered = delivered(c, "100", "1000000");
        UUID h1 = posted(c, delivered.line(), "100", "00000001").requireId();
        replaced(c, h1, correction(NEXT_MONTH, delivered.line(), "1100000", VatCategory.STANDARD), "00000002");

        assertThat(month(c, "2026-06-01", "2026-06-30")).isEqualTo("100 100000000 10000 99990000");
        assertThat(month(c, "2026-07-01", "2026-07-31")).isEqualTo("0 10000000 0 10000000");
        assertThat(ledger(c, "33311", LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30)))
                .isEqualByComparingTo("-10000000");
        assertThat(ledger(c, "33311", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31)))
                .isEqualByComparingTo("-1000000");
        for (String range : List.of("from=2026-06-01&to=2026-06-30", "from=2026-06-01&to=2026-07-31")) {
            JsonNode check = report(c, "/api/reports/sales/reconciliation?" + range);
            assertThat(check.get("revenue").get("difference").asString()).isEqualTo("0");
            assertThat(check.get("cost").get("difference").asString()).isEqualTo("0");
            assertThat(check.get("uninvoiced").get("lines").asLong()).isZero();
            assertThat(check.get("uninvoiced").get("cost").asString()).isEqualTo("0");
        }
    }

    /** Khớp tay chen vào giữa lúc lập và lúc vào sổ: sự kiện đảo vào hàng đợi lỗi, bỏ khớp rồi hạch toán lại thì qua. */
    @Test
    void aManualClearingBlocksTheReplacementUntilItIsCancelled() throws Exception {
        Company c = rich("TT5");
        Delivered delivered = delivered(c, "10", "1000000");
        UUID h1 = posted(c, delivered.line(), "5", "00000001").requireId();
        UUID h2 = posted(c, delivered.line(), "5", "00000002").requireId();
        UUID advance = received(c, cash(c), PAID, h2, "5500000");
        UUID surplus = received(c, cashOf(c), PAID, null, "2000000");
        assertThat(List.of(open(c, h2), open(c, advance), open(c, surplus))).containsExactly("0", "0", "-2000000");

        SalesInvoice issued = replacementIssued(
                c, h1, correction(LATER, delivered.line(), "1100000", VatCategory.STANDARD), "00000003");
        UUID clearing = as(
                        c,
                        c.maker(),
                        () -> openItems.clear(
                                List.of(
                                        new OpenItemBook.Part(item(c, h1), new BigDecimal("2000000")),
                                        new OpenItemBook.Part(item(c, surplus), new BigDecimal("2000000"))),
                                null),
                        CLEARING)
                .clearing()
                .getId();
        processor.processBatch();
        UUID r1 = issued.requireId();
        assertThat(postingEvents(c, r1)).isEqualTo("{SAL-INV=POSTED, SAL-INV-REV=ERROR}");
        assertThat(load(c, r1).getStatus()).isEqualTo(DocumentStatus.POSTED);

        as(c, c.maker(), () -> openItems.cancel(clearing, 0, "Khớp nhầm vào hóa đơn đã thay thế"), CLEARING);
        retry(c, r1, "SAL-INV-REV");
        assertThat(postingEvents(c, r1)).isEqualTo("{SAL-INV=POSTED, SAL-INV-REV=POSTED}");
        assertThat(List.of(open(c, h1), open(c, r1), open(c, surplus), receivable(c)))
                .containsExactly("0", "6050000", "-2000000", "4050000");

        // Đang khớp tay thì không lập được hóa đơn thay thế.
        as(
                c,
                c.maker(),
                () -> openItems.clear(
                        List.of(
                                new OpenItemBook.Part(item(c, r1), new BigDecimal("2000000")),
                                new OpenItemBook.Part(item(c, surplus), new BigDecimal("2000000"))),
                        null),
                CLEARING);
        assertThatThrownBy(() -> replace(c, r1, correction(LATER, delivered.line(), "1000000", VatCategory.STANDARD)))
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_REPLACEABLE));
    }

    /** Tình huống 22: mã số thuế đổi thì hóa đơn thay thế dùng mã mới và cần văn bản thỏa thuận, giảm giá trên hóa đơn cũ dùng mã cũ. */
    @Test
    void theBuyerOfAnIssuedInvoiceIsKeptAndTheReplacementUsesTheNewTaxCode() throws Exception {
        Company c = rich("TT6");
        update(c, "update md.customer set tax_code = '0100109106' where id = :id", c.customer());
        Delivered delivered = delivered(c, "10", "1000000");
        SalesInvoice h1 = posted(c, delivered.line(), "4", "00000001");
        SalesInvoice h2 = posted(c, delivered.line(), "6", "00000002");
        assertThat(h1.getBuyerTaxCode()).isEqualTo("0100109106");
        changeTaxCode(c, "0101243150");

        SalesReturn allowance = approvedReturn(c, SalesReturnKind.ALLOWANCE, h2, LATER, "100000");
        assertThat(allowance.getBuyerTaxCode())
                .as("điều chỉnh theo mã trên hóa đơn gốc")
                .isEqualTo("0100109106");
        dispatchJob.run();
        assertThat(lastSent(c)).contains("\"jobType\":\"EINVOICE_ADJUST\"", "\"taxCode\":\"0100109106\"");

        UUID r1 = replace(c, h1.requireId(), correction(LATER, delivered.line(), "1000000", VatCategory.STANDARD))
                .requireId();
        assertThatThrownBy(() -> submit(c, r1))
                .as("người mua có mã số thuế thì cần văn bản thỏa thuận")
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_INVALID))
                .satisfies(e -> assertThat(((BusinessException) e).violations())
                        .extracting("field")
                        .containsExactly("agreementNo"));
        as(
                c,
                c.maker(),
                () -> invoices.updateReplacement(
                        r1,
                        version(invoices.get(r1)),
                        correction(LATER, delivered.line(), "1000000", VatCategory.STANDARD, "TT-01", PAID)),
                INVOICING);
        submit(c, r1);
        SalesInvoice approved = approve(c, r1);
        assertThat(approved.getBuyerTaxCode()).isEqualTo("0101243150");
        dispatchJob.run();
        assertThat(lastSent(c))
                .contains(
                        "\"jobType\":\"EINVOICE_REPLACE\"",
                        "\"taxCode\":\"0101243150\"",
                        "\"number\":\"00000001\"",
                        "\"agreementNo\":\"TT-01\"",
                        "\"agreementDate\":\"2026-06-17\"",
                        "\"reason\":\"" + REASON + "\"");
        result(approved.getEinvoiceJobId(), issued("00000003", LATER));
        processor.processBatch();
        assertThat(List.of(open(c, h1.requireId()), open(c, r1))).containsExactly("0", "4400000");
    }

    @Test
    void aReplacementIsRefusedWhenTheOldInvoiceIsNotFreeOrNothingRelevantChanges() throws Exception {
        Company c = rich("TT7");
        Company other = company("TT8");
        Delivered delivered = delivered(c, "10", "1000000");
        UUID line = delivered.line();
        SalesInvoiceService.ReplacementInput input = correction(LATER, line, "1100000", VatCategory.STANDARD);
        UUID pending = approved(c, line, "1").requireId();
        assertThatThrownBy(() -> replace(c, pending, input))
                .as("chưa phát hành")
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_REPLACEABLE));

        SalesInvoice returned = posted(c, line, "2", "00000002");
        createReturn(c, SalesReturnKind.RETURN, returned, DAY, "1");
        assertThatThrownBy(() -> replace(c, returned.requireId(), input))
                .as("đã có chứng từ trả lại, kể cả bản nháp")
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_REPLACEABLE));

        SalesInvoice h1 = posted(c, line, "3", "00000003");
        UUID old = h1.requireId();
        assertThatThrownBy(() -> replace(other, old, input)).satisfies(e -> assertCode(e, CommonErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> replace(c, old, correction(DAY.minusDays(1), line, "1100000", VatCategory.STANDARD)))
                .as("trước ngày hóa đơn cũ")
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_INVALID));
        assertThatThrownBy(() -> replace(c, old, correction(LATER, UUID.randomUUID(), "1", VatCategory.STANDARD)))
                .as("dòng lạ")
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_INVALID));

        UUID r1 = replace(c, old, correction(LATER, line, "1000000", VatCategory.STANDARD))
                .requireId();
        assertThatThrownBy(() -> submit(c, r1))
                .as("không khác gì hóa đơn cũ")
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_INVALID))
                .satisfies(e -> assertThat(((BusinessException) e).violations())
                        .extracting("field")
                        .containsExactly("lines"));
        assertThatThrownBy(() -> replace(c, old, input))
                .as("đã có hóa đơn thay thế")
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_REPLACEABLE));
        assertThatThrownBy(() -> createReturn(c, SalesReturnKind.RETURN, h1, DAY, "1"))
                .as("hóa đơn đang được thay thế thì không trả lại hàng")
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_INVALID));

        // REST: sửa đúng đường, đăng nhập hai lớp ở lúc duyệt.
        var maker = authentication(TestPrincipals.user(c.tenant(), c.maker(), INVOICING));
        String api = "/api/sales-invoices/" + r1;
        String body = "{\"docDate\":\"2026-06-20\",\"reason\":\"" + REASON + "\",\"lines\":[{\"deliveryLineId\":\""
                + line + "\",\"unitPrice\":\"1200000\",\"vatCategory\":\"STANDARD\"}]}";
        mvc.perform(put(api).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"customerId\":\""
                                + c.customer() + "\",\"description\":\"Sửa\",\"lines\":[{\"deliveryLineId\":\"" + line
                                + "\",\"quantity\":\"1\"}]}")
                        .header("If-Match", etag(c, r1))
                        .with(maker))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(put(api + "/replacement")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("If-Match", etag(c, r1))
                        .with(maker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value("3960000"))
                .andExpect(jsonPath("$.replacement.replacesId").value(old.toString()))
                .andExpect(jsonPath("$.replacement.taxDate").value("2026-06-15"));
        mvc.perform(get("/api/sales-invoices/" + old).with(maker))
                .andExpect(jsonPath("$.replacementId").value(r1.toString()));
        submit(c, r1);
        mvc.perform(postJson(api + "/approve", "{}")
                        .header("If-Match", etag(c, r1))
                        .with(authentication(TestPrincipals.userWithoutMfa(c.tenant(), c.approver(), INVOICING))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));

        // Mức dùng hạn mức chỉ thêm phần lớn hơn hóa đơn cũ; bị từ chối thì hủy, hóa đơn cũ thay lại được.
        BigDecimal before = exposureOfNewOrder(c, "1", "1000");
        SalesInvoice approved = approve(c, r1);
        assertThat(exposureOfNewOrder(c, "1", "1000").subtract(before)).isEqualByComparingTo("660000");
        assertThat(invoiced(c, delivered)).isEqualTo("6.0000/6.0000");
        result(approved.getEinvoiceJobId(), rejected());
        cancel(c, r1);
        assertThat(invoiced(c, delivered))
                .as("hóa đơn thay thế không giữ số nào")
                .isEqualTo("6.0000/6.0000");
        assertThat(exposureOfNewOrder(c, "1", "1000")).isEqualByComparingTo(before);
        assertThat(load(c, old).getReplacementId()).isNull();
        assertThat(replace(c, old, input).getTotalAmount()).isEqualByComparingTo("3630000");
    }

    @Test
    void replacingTwiceOrReplacingAndReturningTogetherLetsExactlyOneThrough() throws Exception {
        Company c = rich("TT9");
        UUID line = delivered(c, "10", "1000000").line();
        SalesInvoiceService.ReplacementInput input = correction(LATER, line, "1100000", VatCategory.STANDARD);
        UUID first = posted(c, line, "5", "00000001").requireId();
        assertOneWins(() -> replace(c, first, input), () -> replace(c, first, input));
        SalesInvoice second = posted(c, line, "5", "00000002");
        assertOneWins(
                () -> replace(c, second.requireId(), input),
                () -> createReturn(c, SalesReturnKind.RETURN, second, DAY, "1"));
    }

    private static void assertOneWins(java.util.function.Supplier<Object> a, java.util.function.Supplier<Object> b) {
        AtomicInteger next = new AtomicInteger();
        List<Concurrency.Outcome<Object>> outcomes = Concurrency.runTogether(
                2, Duration.ofSeconds(30), () -> next.getAndIncrement() == 0 ? a.get() : b.get());
        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> !outcome.isSuccess())
                .allSatisfy(outcome -> assertThat(outcome.error()).isInstanceOf(BusinessException.class));
    }

    private static final String[] PAYMENTS = {
        "finance.payment:read", "finance.payment:create", "finance.payment:approve"
    };
    private static final String[] CLEARING = {
        "accounting.open-item:read", "accounting.open-item:update", "accounting.open-item:cancel"
    };
    private static final String[] POSTING = {"accounting.posting-event:read", "accounting.posting-event:post"};

    private void rule(Company c, String status) {
        update(
                c,
                "update acc.posting_rule set status = '" + status + "' where event_code = 'SAL-INV' and id <> :id",
                UUID.randomUUID());
    }

    private void retry(Company c, UUID document, String code) {
        UUID event = inTenant(
                c,
                () -> jdbc.sql("select id from acc.posting_event where document_id = :id and event_code = :code")
                        .param("id", document)
                        .param("code", code)
                        .query(UUID.class)
                        .single());
        as(c, c.maker(), () -> postingEvents.retry(event, version(postingEvents.get(event))), POSTING);
    }

    private UUID item(Company c, UUID document) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from acc.open_item where source_doc_id = :id and open_amount > 0")
                        .param("id", document)
                        .query(UUID.class)
                        .single());
    }

    private UUID cashOf(Company c) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from fin.cash_account")
                        .query(UUID.class)
                        .single());
    }

    private void changeTaxCode(Company c, String taxCode) {
        String[] update = {"masterdata.customer:read", "masterdata.customer:update"};
        String[] approve = {"masterdata.customer:read", "masterdata.customer:approve"};
        String name = as(c, c.maker(), () -> customers.get(c.customer()).getName(), update);
        PartnerIdentityChange change = as(
                c,
                c.maker(),
                () -> identityChanges.create(
                        PartnerKind.CUSTOMER, c.customer(), name, taxCode, "Khách đổi mã số thuế từ tháng này"),
                update);
        as(c, c.approver(), () -> identityChanges.approve(change.requireId(), version(change), null), approve);
    }

    private static String lastSent(Company c) {
        return StubIntegrationGateway.receivedFrom(c.tenant()).getLast().body();
    }

    private String etag(Company c, UUID id) {
        return "\"" + version(load(c, id)) + "\"";
    }

    private JsonNode report(Company c, String uri) throws Exception {
        return json.readTree(mvc.perform(get(uri).with(authentication(
                        TestPrincipals.user(c.tenant(), c.maker(), "reporting.sales:read", "inventory.cost:read"))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    }

    /** Một tháng của báo cáo: số lượng, doanh thu thuần, giá vốn, lãi gộp. */
    private String month(Company c, String from, String to) throws Exception {
        JsonNode row = report(c, "/api/reports/sales?groupBy=ITEM&from=" + from + "&to=" + to)
                .get("rows")
                .get("items")
                .get(0);
        JsonNode amounts = row.get("amounts");
        return new BigDecimal(row.get("quantity").asString()).toBigInteger() + " "
                + amounts.get("netRevenue").asString() + " "
                + amounts.get("cost").asString() + " "
                + amounts.get("grossProfit").asString();
    }
}
