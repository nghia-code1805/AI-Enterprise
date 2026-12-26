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
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.returns.SalesReturnKind;
import vn.mep.sales.internal.returns.SalesReturnService;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.StubIntegrationGateway;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hóa đơn thu nhập khác (đợt bổ sung lát 3c, ADR 0069), số tính tay ở {@code docs/phases/bo-sung/data} tình huống 21: bán máy cũ vào 711,
 * đi cùng đường phát hành, thu tiền, hủy, thay thế với hóa đơn bán hàng mà không vào báo cáo doanh thu.
 */
@MepWorkerIntegrationTest
class OtherIncomeInvoiceIT extends InvoiceReplacementTestSupport {

    private static final String PATH = "/api/sales-invoices";

    @Autowired
    ObjectMapper json;

    /** Tình huống 21, qua REST. */
    @Test
    void anOldMachineIsSoldAsOtherIncomeAndNeverEntersTheRevenueReport() throws Exception {
        Company c = rich("TNK1");
        Delivered delivered = delivered(c, "10", "1000000");
        posted(c, delivered.line(), "10", "00000001");
        String revenue = revenueReport(c, "2026-06-30");

        var maker = authentication(TestPrincipals.user(c.tenant(), c.maker(), INVOICING));
        JsonNode draft =
                json.readTree(mvc.perform(postJson(PATH, body(c, "OTHER_INCOME", "\"incomeLines\":[" + MACHINE + "]"))
                                .with(maker))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.kind").value("OTHER_INCOME"))
                        .andExpect(jsonPath("$.lines").isEmpty())
                        .andExpect(jsonPath("$.incomeLines[0].description").value("Máy cắt cũ"))
                        .andExpect(jsonPath("$.incomeLines[0].accountCode").value("711"))
                        .andExpect(jsonPath("$.amount").value("30000000"))
                        .andExpect(jsonPath("$.vatAmount").value("3000000"))
                        .andExpect(jsonPath("$.totalAmount").value("33000000"))
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray());
        UUID id = UUID.fromString(draft.get("id").asString());
        submit(c, id);
        SalesInvoice approved = approve(c, id);
        assertThat(approved.getDocNo()).as("chung dãy số với hóa đơn bán").isEqualTo("HDB-2026-000002");
        dispatchJob.run();
        JsonNode sent = json.readTree(
                StubIntegrationGateway.receivedFrom(c.tenant()).getLast().body());
        JsonNode line = sent.findValue("lines").get(0);
        assertThat(line.get("itemName").asString()).isEqualTo("Máy cắt cũ");
        assertThat(line.path("itemCode").asString("")).as("không có mã hàng").isEmpty();

        result(approved.getEinvoiceJobId(), issued("00000002"));
        processor.processBatch();
        SalesInvoice posted = load(c, id);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(postingEvents(c, id)).isEqualTo("{SAL-OTH=POSTED}");
        assertThat(entry(c, id)).containsExactlyInAnyOrder("131 33000000", "711 -30000000", "33311 -3000000");
        assertThat(openItem(c, id)).isEqualTo("1C26TAA-00000002 " + DAY.plusDays(30) + " 33000000");
        assertThat(receivable(c)).isEqualTo("44000000");
        received(c, cash(c), DAY, id, "33000000");
        assertThat(List.of(open(c, id), receivable(c))).containsExactly("0", "11000000");
        // Ngày cuối khác để không nhận kết quả báo cáo còn giữ trong bộ nhớ.
        assertThat(revenueReport(c, "2026-06-29"))
                .as("báo cáo doanh thu không đổi")
                .isEqualTo(revenue);
        assertThat(count(c, "select count(*) from inv.stock_move where id = :id", id))
                .isZero();
        integrityJob.run();
        assertThat(count(c, "select count(*) from plt.document_integrity_issue where document_id = :id", id))
                .isZero();

        Company other = company("TNK2");
        mvc.perform(get(PATH + "/" + id)
                        .with(authentication(TestPrincipals.user(other.tenant(), other.maker(), INVOICING))))
                .andExpect(status().isNotFound());
        assertThatThrownBy(() -> as(
                        c,
                        c.maker(),
                        () -> returns.create(
                                SalesReturnKind.ALLOWANCE,
                                id,
                                new SalesReturnService.ReturnContent(
                                        DAY,
                                        null,
                                        "Giảm giá máy",
                                        List.of(new SalesReturnService.LineInput(
                                                UUID.randomUUID(), null, BigDecimal.TEN)))),
                        RETURNS))
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_INVALID));
    }

    /** Mỗi loại hóa đơn chỉ nhận dòng của nó, tài khoản chỉ 711, loại không đổi sau khi lập. */
    @Test
    void eachKindTakesOnlyItsOwnLines() throws Exception {
        Company c = company("TNK3");
        assertThat(fields(() -> income(c))).containsExactly("incomeLines");
        assertThat(fields(() -> income(c, machine("0", "-1", "511"))))
                .containsExactly("incomeLines[0].quantity", "incomeLines[0].unitPrice", "incomeLines[0].accountCode");
        assertThat(fields(() -> income(c, machine("1", "0", null))))
                .as("tổng thanh toán bằng 0")
                .containsExactly("incomeLines");

        var maker = authentication(TestPrincipals.user(c.tenant(), c.maker(), INVOICING));
        mvc.perform(postJson(PATH, body(c, "GOODS", "\"incomeLines\":[" + MACHINE + "]"))
                        .with(maker))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("incomeLines"));
        String delivery = "\"lines\":[{\"deliveryLineId\":\"" + UUID.randomUUID() + "\",\"quantity\":\"1\"}]";
        mvc.perform(postJson(PATH, body(c, "OTHER_INCOME", delivery)).with(maker))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("lines"));
        mvc.perform(postJson(PATH, body(c, "OTHER_INCOME", "\"incomeLines\":[{}]"))
                        .with(maker))
                .andExpect(status().isBadRequest());

        SalesInvoice draft = income(c, machine("1", "30000000", null), machine("2", "500000", "7111"));
        assertThat(draft.getAmount()).isEqualByComparingTo("31000000");
        String path = PATH + "/" + draft.requireId();
        mvc.perform(put(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(c, "GOODS", delivery))
                        .header("If-Match", "\"" + draft.getVersion() + "\"")
                        .with(maker))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("kind"));
        mvc.perform(put(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(c, "OTHER_INCOME", "\"incomeLines\":[" + MACHINE + "]"))
                        .header("If-Match", "\"" + draft.getVersion() + "\"")
                        .with(maker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.incomeLines.length()").value(1))
                .andExpect(jsonPath("$.totalAmount").value("33000000"));
    }

    /** Bị từ chối thì hủy được, và mức dùng hạn mức trả lại đúng phần của hóa đơn. */
    @Test
    void aRejectedInvoiceIsCancelled() throws Exception {
        Company c = rich("TNK4");
        UUID id = income(c, machine("1", "30000000", null)).requireId();
        submit(c, id);
        SalesInvoice approved = approve(c, id);
        assertThat(exposureOfNewOrder(c, "1", "1000000")).isEqualByComparingTo("34100000");
        result(approved.getEinvoiceJobId(), rejected());
        assertThat(cancel(c, id).getCancelledAt()).isNotNull();
        assertThat(exposureOfNewOrder(c, "1", "1000000")).isEqualByComparingTo("1100000");
        processor.processBatch();
        assertThat(entry(c, id)).isEmpty();
    }

    /** Hóa đơn thay thế sửa được mọi dòng; tiền đã thu theo sang hóa đơn mới. */
    @Test
    void aReplacementMayRewriteEveryLine() throws Exception {
        Company c = rich("TNK5");
        UUID old = income(c, machine("1", "30000000", null)).requireId();
        submit(c, old);
        result(approve(c, old).getEinvoiceJobId(), issued("00000001"));
        processor.processBatch();
        UUID receipt = received(c, cash(c), LocalDate.of(2026, 6, 17), old, "33000000");

        assertThat(fields(() -> replace(c, old, correction(LATER, UUID.randomUUID(), "1", VatCategory.STANDARD))))
                .containsExactly("lines");
        UUID same = replace(c, old, rewritten(null)).requireId();
        assertThat(fields(() -> as(
                        c,
                        c.maker(),
                        () -> {
                            invoices.submit(same, null);
                            return same;
                        },
                        INVOICING)))
                .as("không khác gì hóa đơn cũ")
                .containsExactly("lines");
        SalesInvoiceService.ReplacementInput input =
                rewritten(List.of(machine("1", "28000000", null), machine("1", "1000000", null)));
        as(c, c.maker(), () -> invoices.updateReplacement(same, version(invoices.get(same)), input), INVOICING);
        submit(c, same);
        result(Objects.requireNonNull(approve(c, same).getEinvoiceJobId()), issued("00000002", LATER));
        processor.processBatch();

        assertThat(postingEvents(c, same)).isEqualTo("{SAL-INV-REV=POSTED, SAL-OTH=POSTED}");
        assertThat(entriesOf(c, same, true))
                .containsExactlyInAnyOrder("131 -33000000", "711 30000000", "33311 3000000");
        assertThat(entriesOf(c, same, false))
                .containsExactlyInAnyOrder("131 31900000", "711 -28000000", "711 -1000000", "33311 -2900000");
        assertThat(List.of(open(c, old), open(c, same), open(c, receipt), receivable(c)))
                .containsExactly("0", "0", "-1100000", "-1100000");
        assertThat(load(c, old).getReplacementId()).isEqualTo(same);
    }

    // ---- hỗ trợ ----

    private static final String MACHINE =
            "{\"description\":\"Máy cắt cũ\",\"unit\":\"Cái\",\"quantity\":\"1\",\"unitPrice\":\"30000000\","
                    + "\"vatCategory\":\"STANDARD\"}";

    private static String body(Company c, String kind, String lines) {
        return "{\"kind\":\"" + kind + "\",\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY
                + "\",\"customerId\":\"" + c.customer() + "\",\"description\":\"Bán máy cũ\"," + lines + "}";
    }

    private static IncomeLines.Input machine(String quantity, String price, @Nullable String account) {
        return new IncomeLines.Input(
                "Máy cắt cũ", "Cái", new BigDecimal(quantity), new BigDecimal(price), VatCategory.STANDARD, account);
    }

    private SalesInvoice income(Company c, IncomeLines.Input... lines) {
        return as(
                c,
                c.maker(),
                () -> invoices.create(new SalesInvoiceService.InvoiceContent(
                        InvoiceKind.OTHER_INCOME, c.org(), DAY, c.customer(), "Bán máy cũ", List.of(), List.of(lines))),
                INVOICING);
    }

    private static SalesInvoiceService.ReplacementInput rewritten(@Nullable List<IncomeLines.Input> lines) {
        return new SalesInvoiceService.ReplacementInput(LATER, null, REASON, null, null, List.of(), lines);
    }

    private static List<String> fields(Runnable action) {
        try {
            action.run();
        } catch (BusinessException e) {
            assertThat(e.errorCode()).isEqualTo(SalesErrorCode.INVOICE_INVALID);
            return e.violations().stream().map(FieldViolation::field).toList();
        }
        throw new AssertionError("Phải bị từ chối.");
    }

    private String revenueReport(Company c, String to) throws Exception {
        StringBuilder reports = new StringBuilder();
        for (String uri : List.of("/api/reports/sales?groupBy=CUSTOMER&", "/api/reports/sales/reconciliation?")) {
            JsonNode body = json.readTree(mvc.perform(get(uri + "from=2026-06-01&to=" + to)
                            .with(authentication(TestPrincipals.user(
                                    c.tenant(), c.maker(), "reporting.sales:read", "inventory.cost:read"))))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray());
            reports.append(body.has("rows") ? body.get("rows") : body.get("revenue"));
        }
        return reports.toString();
    }
}
