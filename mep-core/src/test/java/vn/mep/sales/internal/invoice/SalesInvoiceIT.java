package vn.mep.sales.internal.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.StubIntegrationGateway;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hóa đơn bán và hóa đơn điện tử (GĐ 2 lát 4, thiết kế GĐ 2 mục 6.5 và 7, ADR 0048, ADR 0049) trên PostgreSQL thật, gateway giả
 * ({@link StubIntegrationGateway}): lập từ dòng giao hàng, duyệt thì tạo việc cùng transaction, worker gửi bằng token của nó, kết quả ghi
 * về bằng token dịch vụ không có tenant, áp một lần, SAL-INV ghi 131/511/33311 với một khoản mở, phiếu thu đóng hóa đơn; bị từ chối thì
 * gửi lại bằng việc mới, không gửi được thì gửi lại đúng việc cũ và vẫn nhận kết quả về muộn.
 */
@MepWorkerIntegrationTest
class SalesInvoiceIT extends SalesInvoicingTestSupport {

    @Test
    void anApprovedInvoiceIsIssuedThroughTheGatewayPostedAndSettledByAReceipt() throws Exception {
        Company c = company("HD1");
        Delivered delivered = delivered(c, "10", "100000");

        SalesInvoice approved = approved(c, delivered.line(), "4");
        UUID id = approved.requireId();
        assertThat(approved.getStatus()).as("chưa ghi sổ khi chưa phát hành").isEqualTo(DocumentStatus.APPROVED);
        assertThat(approved.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.PENDING_ISSUE);
        assertThat(approved.getDocNo()).isEqualTo("HDB-2026-000001");
        assertThat(approved.getTotalAmount()).isEqualByComparingTo("440000");
        assertThat(invoiced(c, delivered)).isEqualTo("4.0000/4.0000");
        assertThat(count(c, "select count(*) from plt.outbox_event where aggregate_id = :id", id))
                .as("chưa phát SAL-INV")
                .isZero();
        // Hóa đơn chờ phát hành vẫn nằm trong mức dùng hạn mức: 660.000 chưa lập + 440.000 chờ phát hành + đơn mới
        // 110.000.
        assertThat(exposureOfNewOrder(c, "1", "100000")).isEqualByComparingTo("1210000");

        dispatchJob.run();
        UUID job = Objects.requireNonNull(approved.getEinvoiceJobId());
        assertThat(StubIntegrationGateway.receivedFrom(c.tenant()))
                .singleElement()
                .satisfies(sent -> {
                    assertThat(sent.idempotencyKey()).isEqualTo(job.toString());
                    assertThat(sent.authorization()).isEqualTo("Bearer " + StubIntegrationGateway.TOKEN);
                    assertThat(sent.body())
                            .contains(
                                    "\"jobId\":\"" + job + "\"",
                                    "\"jobType\":\"EINVOICE_ISSUE\"",
                                    "\"taxCode\":\"0101234567\"",
                                    "\"address\":\"Số 1 đường Sản Xuất\"")
                            .contains(
                                    "\"docNo\":\"HDB-2026-000001\"", "\"totalAmount\":\"440000\"", "\"unit\":\"Cái\"");
                });
        assertThat(jobStatus(c, job)).isEqualTo("SENT 1");
        dispatchJob.run();
        assertThat(StubIntegrationGateway.receivedFrom(c.tenant()))
                .as("đã nhận thì không gửi lại")
                .hasSize(1);

        // Người dùng của tenant không gọi được đường kết quả, kể cả khi token mang mã quyền; client dịch vụ gửi hai lần
        // cũng được.
        postResult(job, issued("00000001"), TestPrincipals.user(c.tenant(), c.maker(), "integration.callback:write"))
                .andExpect(status().isForbidden());
        postResult(job, issued("00000001"), gateway()).andExpect(status().isNoContent());
        postResult(job, issued("00000099"), gateway()).andExpect(status().isNoContent());
        postResult(UUID.randomUUID(), issued("00000001"), gateway()).andExpect(status().isNotFound());

        resultJob.run();
        resultJob.run();
        SalesInvoice issued = load(c, id);
        assertThat(issued.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.ISSUED);
        assertThat(issued.getEinvoiceNo()).as("kết quả đầu tiên thắng").isEqualTo("00000001");
        assertThat(issued.getDueDate()).isEqualTo(DAY.plusDays(30));
        assertThat(jobStatus(c, job)).isEqualTo("SUCCEEDED 1");
        assertThat(count(c, "select count(*) from plt.outbox_event where aggregate_id = :id", id))
                .isEqualTo(1L);

        processor.processBatch();
        assertThat(load(c, id).getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(entry(c, id)).containsExactlyInAnyOrder("131 440000", "511 -400000", "33311 -40000");
        assertThat(openItem(c, id)).isEqualTo("1C26TAA-00000001 2026-07-15 440000");
        assertThat(history(c, id))
                .as("ghi trạng thái phát hành không thành sửa chứng từ")
                .doesNotContain("EDIT:APPROVED");
        mvc.perform(get("/api/sales-invoices/" + id + "/einvoice-xml")
                        .with(authentication(TestPrincipals.user(c.tenant(), c.maker(), INVOICING))))
                .andExpect(status().isOk())
                .andExpect(content().bytes(XML.getBytes(StandardCharsets.UTF_8)));
        integrityJob.run();
        assertThat(count(c, "select count(*) from plt.document_integrity_issue where document_id = :id", id))
                .isZero();

        // Phiếu xuất đã có hóa đơn thì không đảo được.
        StockMove reversal = as(c, c.maker(), () -> moves.reverse(delivered.move(), null, null), KEEPER);
        as(c, c.maker(), () -> moves.submit(reversal.requireId(), null), KEEPER);
        assertThatThrownBy(() -> as(c, c.approver(), () -> moves.approve(reversal.requireId(), 1, null, null), KEEPER))
                .satisfies(e -> assertCode(e, SalesErrorCode.DELIVERY_INVOICED));

        // Phiếu thu chỉ đích danh hóa đơn: khoản mở về 0.
        receive(c, id, "440000");
        assertThat(openItem(c, id)).isEqualTo("1C26TAA-00000001 2026-07-15 0");
    }

    @Test
    void aRejectedInvoiceIsReissuedWithANewJob() throws Exception {
        Company c = company("HD2");
        SalesInvoice approved = approved(c, delivered(c, "2", "50000").line(), "2");
        UUID id = approved.requireId();
        UUID first = Objects.requireNonNull(approved.getEinvoiceJobId());
        assertThatThrownBy(() -> reissue(c, id))
                .as("đang chờ phát hành thì không gửi lại")
                .satisfies(e -> assertCode(e, SalesErrorCode.EINVOICE_INVALID_STATE));
        dispatchJob.run();
        postResult(first, "{\"outcome\":\"FAILED\",\"error\":\"Mã số thuế người mua sai\"}", gateway())
                .andExpect(status().isNoContent());
        resultJob.run();
        SalesInvoice failed = load(c, id);
        assertThat(failed.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.FAILED);
        assertThat(failed.getEinvoiceError()).isEqualTo("Mã số thuế người mua sai");
        assertThat(failed.getStatus()).isEqualTo(DocumentStatus.APPROVED);

        SalesInvoice again = reissue(c, id);
        UUID second = Objects.requireNonNull(again.getEinvoiceJobId());
        assertThat(second).as("bị từ chối dứt khoát: việc mới").isNotEqualTo(first);
        assertThat(again.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.PENDING_ISSUE);
        assertThat(again.getEinvoiceError()).isNull();
        dispatchJob.run();
        postResult(second, issued("00000007"), gateway()).andExpect(status().isNoContent());
        resultJob.run();
        processor.processBatch();
        assertThat(load(c, id).getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(entry(c, id)).containsExactlyInAnyOrder("131 110000", "511 -100000", "33311 -10000");
        mvc.perform(get("/api/integration-jobs")
                        .param("status", "FAILED")
                        .with(authentication(TestPrincipals.user(c.tenant(), c.maker(), INVOICING))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(first.toString()));
    }

    @Test
    void anUndeliveredInvoiceKeepsItsJobSoItIsNeverIssuedTwice() throws Exception {
        Company c = company("HD3");
        SalesInvoice approved = approved(c, delivered(c, "2", "50000").line(), "1");
        UUID id = approved.requireId();
        UUID job = Objects.requireNonNull(approved.getEinvoiceJobId());
        StubIntegrationGateway.respond(c.tenant(), 503);

        dispatchJob.run();
        assertThat(jobStatus(c, job)).isEqualTo("PENDING 1");
        dispatchJob.run();
        assertThat(StubIntegrationGateway.receivedFrom(c.tenant()))
                .as("chưa tới giờ thử lại")
                .hasSize(1);
        assertThat(load(c, id).getEinvoiceStatus())
                .as("gateway lỗi: vẫn chờ phát hành")
                .isEqualTo(EInvoiceStatus.PENDING_ISSUE);
        for (int i = 0; i < 5; i++) {
            clock.advance(Duration.ofMinutes(31));
            dispatchJob.run();
        }
        assertThat(jobStatus(c, job)).isEqualTo("FAILED 6");
        assertThat(load(c, id).getEinvoiceStatus()).isEqualTo(EInvoiceStatus.FAILED);

        // Gateway có thể đã nhận: gửi lại phải dùng đúng việc cũ.
        StubIntegrationGateway.respond(c.tenant(), 202);
        assertThat(reissue(c, id).getEinvoiceJobId()).isEqualTo(job);
        dispatchJob.run();
        assertThat(jobStatus(c, job)).isEqualTo("SENT 1");
        assertThat(StubIntegrationGateway.receivedFrom(c.tenant()))
                .extracting(StubIntegrationGateway.Received::idempotencyKey)
                .containsOnly(job.toString())
                .hasSize(7);
        postResult(job, issued("00000003"), gateway()).andExpect(status().isNoContent());
        resultJob.run();
        assertThat(load(c, id).getEinvoiceStatus()).isEqualTo(EInvoiceStatus.ISSUED);
    }

    @Test
    void aLateResultIsAcceptedAfterTheInvoiceWasGivenUpAsUndelivered() throws Exception {
        Company c = company("HD4");
        SalesInvoice approved = approved(c, delivered(c, "1", "50000").line(), "1");
        UUID job = Objects.requireNonNull(approved.getEinvoiceJobId());
        StubIntegrationGateway.respond(c.tenant(), 503);
        for (int i = 0; i < 6; i++) {
            dispatchJob.run();
            clock.advance(Duration.ofMinutes(31));
        }
        assertThat(load(c, approved.requireId()).getEinvoiceStatus()).isEqualTo(EInvoiceStatus.FAILED);

        postResult(job, issued("00000004"), gateway()).andExpect(status().isNoContent());
        assertThatThrownBy(() -> reissue(c, approved.requireId()))
                .as("kết quả vừa về, chưa áp: không gửi lại")
                .satisfies(e -> assertCode(e, CommonErrorCode.CONFLICT));
        resultJob.run();
        assertThat(load(c, approved.requireId()).getEinvoiceStatus()).isEqualTo(EInvoiceStatus.ISSUED);
        assertThat(jobStatus(c, job)).startsWith("SUCCEEDED");
    }

    @Test
    void theJobIsWrittenWithTheApprovalAndDeliveriesAreNeverInvoicedTwice() throws Exception {
        Company c = company("HD5");
        Delivered delivered = delivered(c, "3", "50000");
        UUID a = submitted(c, delivered.line(), "2");
        UUID b = submitted(c, delivered.line(), "2");

        // Rollback lần duyệt: không có việc nào.
        assertThatThrownBy(() -> as(
                        c,
                        c.approver(),
                        () -> tx.execute(s -> {
                            invoices.approve(a, version(invoices.get(a)), null, null);
                            throw new IllegalStateException("hỏng sau khi duyệt");
                        }),
                        INVOICING))
                .isInstanceOf(IllegalStateException.class);
        assertThat(count(c, "select count(*) from plt.integration_job where source_doc_id = :id", a))
                .isZero();
        assertThat(invoiced(c, delivered)).isEqualTo("0.0000/0.0000");

        // Hai hóa đơn 2 + 2 trên 3 đã giao, duyệt đồng thời: đúng một hóa đơn qua.
        List<UUID> ids = List.of(a, b);
        AtomicInteger next = new AtomicInteger();
        List<Concurrency.Outcome<DocumentStatus>> outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> approve(c, ids.get(next.getAndIncrement())).getStatus());
        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> !outcome.isSuccess())
                .singleElement()
                .satisfies(outcome -> assertCode(outcome.error(), SalesErrorCode.INVOICE_QUANTITY_EXCEEDED));
        assertThat(invoiced(c, delivered)).isEqualTo("2.0000/2.0000");
    }

    @Test
    void invoicesAreValidatedIsolatedByTenantAndGuardedByPermissions() throws Exception {
        Company c = company("HD6");
        Company other = company("HD7");
        Delivered delivered = delivered(c, "2", "50000");

        assertThatThrownBy(() -> create(c, other.customer(), delivered.line(), "1"))
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_INVALID));
        assertThatThrownBy(() -> create(other, other.customer(), delivered.line(), "1"))
                .as("tenant khác không thấy dòng giao hàng")
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_INVALID));
        assertThatThrownBy(() -> create(c, c.customer(), delivered.line(), "3"))
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_QUANTITY_EXCEEDED));
        UUID id = create(c, c.customer(), delivered.line(), "1").requireId();
        assertThatThrownBy(() -> load(other, id)).satisfies(e -> assertCode(e, CommonErrorCode.NOT_FOUND));
        assertThat(count(other, "select count(*) from sal.invoice where id = :id", id))
                .isZero();
        assertThatThrownBy(() -> as(c, c.maker(), () -> invoices.get(id), SALES))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> as(c, c.maker(), () -> invoices.reissue(id, 0), "sales.invoice:create"))
                .isInstanceOf(AccessDeniedException.class);

        // Hóa đơn GTGT cần mã số thuế người bán.
        update(c, "update md.org_unit set tax_code = null where id = :id", c.org());
        assertThatThrownBy(() -> as(c, c.maker(), () -> invoices.submit(id, null), INVOICING))
                .satisfies(e -> assertCode(e, SalesErrorCode.INVOICE_INVALID));
        update(c, "update md.org_unit set tax_code = '0101234567' where id = :id", c.org());
        as(c, c.maker(), () -> invoices.submit(id, null), INVOICING);
        assertThatThrownBy(() ->
                        as(c, c.maker(), () -> invoices.approve(id, version(invoices.get(id)), null, null), INVOICING))
                .as("người lập không tự duyệt")
                .isInstanceOf(BusinessException.class);

        // REST: chọn dòng giao hàng, lập hóa đơn, kết quả sai dạng bị từ chối.
        var user = authentication(TestPrincipals.user(c.tenant(), c.maker(), INVOICING));
        mvc.perform(get("/api/delivery-lines")
                        .param("customerId", c.customer().toString())
                        .with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(delivered.line().toString()))
                .andExpect(jsonPath("$.items[0].remainingQuantity").value("2.0000"))
                .andExpect(jsonPath("$.items[0].costAmount").doesNotExist());
        mvc.perform(postJson(
                                "/api/sales-invoices",
                                "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"customerId\":\""
                                        + c.customer()
                                        + "\",\"description\":\"Qua API\",\"lines\":[{\"deliveryLineId\":\""
                                        + delivered.line() + "\",\"quantity\":\"1\"}]}")
                        .with(user))
                .andExpect(status().isCreated())
                .andExpect(header().exists("ETag"))
                .andExpect(jsonPath("$.totalAmount").value("55000"))
                .andExpect(jsonPath("$.einvoiceStatus").doesNotExist());
        SalesInvoice approved = approve(c, id);
        UUID job = Objects.requireNonNull(approved.getEinvoiceJobId());
        postResult(job, issued("1").replace("\"documentSha256\":\"", "\"documentSha256\":\"00"), gateway())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("documentSha256"));
        postResult(job, "{\"outcome\":\"FAILED\"}", gateway()).andExpect(status().isBadRequest());
        assertThatThrownBy(() -> as(
                        c,
                        UUID.randomUUID(),
                        () -> customers.deactivate(c.customer(), version(customers.get(c.customer()))),
                        "masterdata.customer:read",
                        "masterdata.customer:update"))
                .satisfies(e -> assertCode(e, MasterDataErrorCode.IN_USE));
    }
}
