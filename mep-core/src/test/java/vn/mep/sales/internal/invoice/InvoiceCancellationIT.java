package vn.mep.sales.internal.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.VatCategory;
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
 * Hủy hóa đơn, chứng từ trả lại bị từ chối phát hành (đợt bổ sung lát 3b, ADR 0069), số tính tay ở {@code docs/phases/bo-sung/data} tình
 * huống 16: chỉ hủy khi có kết quả từ chối, trả lại số đã lập hóa đơn, không hủy và gửi lại cùng lúc.
 */
@MepWorkerIntegrationTest
class InvoiceCancellationIT extends InvoiceReplacementTestSupport {

    private static final String WHY = "Hóa đơn bị từ chối, lập lại hóa đơn khác";

    /** Tình huống 16: mức dùng hạn mức không đổi qua cả năm bước. */
    @Test
    void aRejectedInvoiceIsCancelledAndTheDeliveryIsInvoicedAgain() throws Exception {
        Company c = rich("HUY1");
        Delivered delivered = delivered(c, "100", "100000");
        assertUsage(c, "11000000");

        SalesInvoice first = rejectedInvoice(c, delivered.line(), "40");
        UUID id = first.requireId();
        assertThat(invoiced(c, delivered)).isEqualTo("40.0000/40.0000");
        assertUsage(c, "11000000");

        var approver = authentication(TestPrincipals.user(c.tenant(), c.approver(), INVOICING));
        String path = "/api/sales-invoices/" + id + "/cancel";
        String etag = "\"" + first.getVersion() + "\"";
        mvc.perform(postJson(path, "{\"reason\":\"" + WHY + "\"}").with(approver))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(postJson(path, "{\"reason\":\"ngắn\"}")
                        .header("If-Match", etag)
                        .with(approver))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        mvc.perform(postJson(path, "{\"reason\":\"" + WHY + "\"}")
                        .header("If-Match", etag)
                        .with(authentication(TestPrincipals.user(
                                c.tenant(), c.approver(), "sales.invoice:read", "sales.invoice:create"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(path, "{\"reason\":\"" + WHY + "\"}")
                        .header("If-Match", etag)
                        .with(approver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.docNo").value("HDB-2026-000001"))
                .andExpect(jsonPath("$.cancellation.reason").value(WHY))
                .andExpect(jsonPath("$.cancellation.cancelledBy")
                        .value(c.approver().toString()));
        assertThat(invoiced(c, delivered)).isEqualTo("0.0000/0.0000");
        assertUsage(c, "11000000");
        assertThatThrownBy(() -> cancel(c, id))
                .as("đã hủy thì không hủy nữa")
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE));
        assertThatThrownBy(() -> reissue(c, id))
                .as("đã hủy thì không gửi lại")
                .satisfies(e -> assertCode(e, SalesErrorCode.EINVOICE_INVALID_STATE));
        assertThatThrownBy(() -> replace(c, id, correction(LATER, delivered.line(), "1", VatCategory.STANDARD)))
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_REPLACEABLE));

        SalesInvoice second = approved(c, delivered.line(), "100");
        assertThat(invoiced(c, delivered)).isEqualTo("100.0000/100.0000");
        assertUsage(c, "11000000");
        result(second.getEinvoiceJobId(), issued("00000001"));
        processor.processBatch();
        assertThat(second.getDocNo()).isEqualTo("HDB-2026-000002");
        assertUsage(c, "11000000");
        assertThat(receivable(c)).isEqualTo("11000000");
        assertThat(entries(c, "SALES_INVOICE", id))
                .as("hóa đơn đã hủy không có bút toán")
                .isEmpty();
        assertThat(load(c, id).getStatus()).isEqualTo(DocumentStatus.APPROVED);
        mvc.perform(get("/api/sales-invoices?from=2026-06-01&to=2026-06-30&status=APPROVED")
                        .with(approver))
                .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.items[0].cancelledAt").isNotEmpty());
    }

    /** Chưa có kết quả từ chối thì hệ thống ngoài có thể đã phát hành: không hủy, chỉ gửi lại. */
    @Test
    void anInvoiceThatMayHaveBeenIssuedIsNeverCancelled() throws Exception {
        Company c = rich("HUY2");
        Delivered delivered = delivered(c, "3", "50000");
        UUID draft = create(c, c.customer(), delivered.line(), "1").requireId();
        assertThatThrownBy(() -> cancel(c, draft)).satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE));

        SalesInvoice approved = approved(c, delivered.line(), "1");
        UUID id = approved.requireId();
        UUID job = Objects.requireNonNull(approved.getEinvoiceJobId());
        assertThatThrownBy(() -> cancel(c, id))
                .as("đang chờ kết quả")
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE));
        StubIntegrationGateway.respond(c.tenant(), 503);
        for (int i = 0; i < 6; i++) {
            dispatchJob.run();
            clock.advance(Duration.ofMinutes(31));
        }
        assertThat(load(c, id).getEinvoiceStatus()).isEqualTo(EInvoiceStatus.FAILED);
        assertThatThrownBy(() -> cancel(c, id))
                .as("chưa gửi tới nơi khác với bị từ chối")
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE))
                .hasMessageContaining("gửi lại");

        // Kết quả từ chối về muộn: áp xong mới hủy được.
        postResult(job, rejected(), gateway()).andExpect(status().isNoContent());
        assertThatThrownBy(() -> cancel(c, id))
                .as("kết quả chưa áp")
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE));
        resultJob.run();
        assertThat(cancel(c, id).getCancelledAt()).isNotNull();

        SalesInvoice issued = posted(c, delivered.line(), "1", "00000002");
        assertThatThrownBy(() -> cancel(c, issued.requireId()))
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE))
                .hasMessageContaining("đã phát hành");

        Company other = company("HUY3");
        assertThatThrownBy(() -> cancel(other, id)).satisfies(e -> assertCode(e, CommonErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> as(c, c.maker(), () -> invoices.cancel(id, 0, WHY), "sales.invoice:create"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void cancellingAndReissuingTogetherLetsExactlyOneThrough() throws Exception {
        Company c = rich("HUY4");
        Delivered delivered = delivered(c, "2", "50000");
        SalesInvoice failed = rejectedInvoice(c, delivered.line(), "2");
        UUID id = failed.requireId();
        long version = version(failed);
        AtomicInteger next = new AtomicInteger();
        List<Concurrency.Outcome<SalesInvoice>> outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> next.getAndIncrement() == 0
                        ? as(c, c.approver(), () -> invoices.cancel(id, version, WHY), INVOICING)
                        : as(c, c.approver(), () -> invoices.reissue(id, version), INVOICING));
        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        SalesInvoice after = load(c, id);
        if (after.getCancelledAt() == null) {
            assertThat(after.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.PENDING_ISSUE);
            assertThat(invoiced(c, delivered)).isEqualTo("2.0000/2.0000");
        } else {
            assertThat(after.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.FAILED);
            assertThat(invoiced(c, delivered)).isEqualTo("0.0000/0.0000");
        }
    }

    /** Chứng từ trả lại bị từ chối: hàng đã về kho thì đảo phiếu nhập trước; hủy rồi phần của nó trên hóa đơn trở lại. */
    @Test
    void aRejectedReturnIsCancelledOnceItsGoodsHaveLeftTheWarehouseAgain() throws Exception {
        Company c = rich("HUY5");
        SalesInvoice invoice = posted(c, delivered(c, "4", "50000").line(), "4", "00000001");
        SalesReturn approved = approvedReturn(c, SalesReturnKind.RETURN, invoice, DAY, "4");
        UUID id = approved.requireId();
        result(approved.getEinvoiceJobId(), rejected());
        StockMove receipt = as(
                c,
                c.maker(),
                () -> moves.createFromSource(new StockMoveService.SourceInput("SALES_RETURN", id, DAY, null, null)),
                KEEPER);
        post(c, receipt.requireId());
        assertThatThrownBy(() -> cancelReturn(c, id))
                .satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE))
                .hasMessageContaining("đảo phiếu nhập");

        StockMove reversal = as(c, c.maker(), () -> moves.reverse(receipt.requireId(), null, null), KEEPER);
        post(c, reversal.requireId());
        assertThatThrownBy(() -> createReturn(c, SalesReturnKind.RETURN, invoice, DAY, "1"))
                .as("phần bị từ chối vẫn giữ chỗ cho tới khi hủy")
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_EXCEEDS_INVOICE));
        SalesReturn cancelled = cancelReturn(c, id);
        assertThat(cancelled.getCancelReason()).isEqualTo(WHY);
        assertThatThrownBy(() -> as(
                        c,
                        c.maker(),
                        () -> moves.createFromSource(
                                new StockMoveService.SourceInput("SALES_RETURN", id, DAY, null, null)),
                        KEEPER))
                .as("đã hủy thì không nhận hàng về")
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_NOT_OPEN));
        SalesReturn again = approvedReturn(c, SalesReturnKind.RETURN, invoice, DAY, "4");
        assertThat(again.getTotalAmount()).isEqualByComparingTo(new BigDecimal("220000"));
    }

    private SalesReturn cancelReturn(Company c, UUID id) {
        return as(c, c.approver(), () -> returns.cancel(id, version(returns.get(id)), WHY), RETURNS);
    }

    /** Mức dùng hạn mức trước khi có đơn mới: đo bằng một đơn 1.000 đồng cộng thuế rồi trừ nó ra. */
    private void assertUsage(Company c, String expected) {
        assertThat(exposureOfNewOrder(c, "1", "1000").subtract(new BigDecimal("1100")))
                .isEqualByComparingTo(expected);
    }
}
