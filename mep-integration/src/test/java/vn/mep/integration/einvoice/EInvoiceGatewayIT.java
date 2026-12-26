package vn.mep.integration.einvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import vn.mep.contracts.integration.EInvoiceAdjustRequest;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.EInvoiceReplaceRequest;
import vn.mep.integration.job.GatewayJobTestSupport;

/**
 * Đường hóa đơn điện tử của gateway trên PostgreSQL thật (role và database do {@code infra/db/init/04-gateway.sql} tạo), lõi giả (ADR
 * 0049): nhận việc một lần dù gửi lại, nhà cung cấp lỗi thì thử lại chứ không báo từ chối, gọi lại cùng khóa không phát hành hai lần,
 * báo kết quả về lõi thất bại thì thử lại.
 */
@SpringBootTest(
        properties = {
            "spring.flyway.enabled=true",
            "management.health.db.enabled=true",
            "mep.einvoice.provider=switchable"
        })
@AutoConfigureMockMvc
class EInvoiceGatewayIT extends GatewayJobTestSupport {

    private static final AtomicReference<EInvoiceProperties.Mode> MODE =
            new AtomicReference<>(EInvoiceProperties.Mode.OK);
    /** Bản giả lập thật với chế độ đổi được lúc chạy, và đồng hồ của test. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Beans {

        @Bean
        EInvoiceProvider switchableProvider(
                JdbcClient jdbc, Clock clock, org.springframework.transaction.support.TransactionTemplate tx) {
            return new EInvoiceProvider() {
                private SimulatedEInvoiceProvider current() {
                    return new SimulatedEInvoiceProvider(
                            jdbc,
                            clock,
                            new EInvoiceProperties("simulated", new EInvoiceProperties.Simulated(MODE.get(), "TAA")));
                }

                @Override
                public Outcome issue(UUID requestId, UUID tenantId, EInvoiceIssueRequest request) {
                    return tx.execute(status -> current().issue(requestId, tenantId, request));
                }

                @Override
                public Outcome adjust(UUID requestId, UUID tenantId, EInvoiceAdjustRequest request) {
                    return tx.execute(status -> current().adjust(requestId, tenantId, request));
                }

                @Override
                public Outcome replace(UUID requestId, UUID tenantId, EInvoiceReplaceRequest request) {
                    return tx.execute(status -> current().replace(requestId, tenantId, request));
                }
            };
        }
    }

    @Autowired
    EInvoiceWorker worker;

    @Autowired
    EInvoiceProvider provider;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void reset() {
        MODE.set(EInvoiceProperties.Mode.OK);
    }

    @Test
    void aJobIsIssuedOnceAndReportedToTheCore() throws Exception {
        UUID job = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        submit(job, tenant);
        submit(job, tenant);
        worker.run();
        submit(job, tenant);
        worker.run();

        assertThat(CORE_CALLS).as("một việc báo một lần").hasSize(1);
        JsonNode result = json.readTree(CORE_CALLS.getFirst());
        assertThat(result.path("outcome").asString()).isEqualTo("SUCCEEDED");
        assertThat(result.path("einvoice").path("series").asString()).isEqualTo("1C26TAA");
        assertThat(result.path("einvoice").path("number").asString()).isEqualTo("00000001");
        assertThat(result.path("einvoice").path("issuedOn").asString()).isEqualTo("2026-06-15");
        String xml = new String(
                Base64.getDecoder().decode(result.path("documentBase64").asString()), StandardCharsets.UTF_8);
        assertThat(xml)
                .contains("<MST>0101234567</MST>", "<THHDVu>Ghế &lt;G01&gt; &amp; phụ kiện</THHDVu>")
                .contains("<SLuong>4</SLuong>", "<TSuat>10%</TSuat>", "<TgTTTBSo>440000</TgTTTBSo>");
        assertThat(issuedCount(tenant)).isEqualTo(1);
        assertThat(CORE_CALLS.getFirst())
                .as("lõi bản cũ từ chối trường nó chưa biết")
                .doesNotContain("bankStatement");

        UUID next = UUID.randomUUID();
        submit(next, tenant);
        worker.run();
        assertThat(json.readTree(CORE_CALLS.getLast())
                        .path("einvoice")
                        .path("number")
                        .asString())
                .as("số tăng dần theo doanh nghiệp")
                .isEqualTo("00000002");
    }

    @Test
    void anUnavailableProviderIsRetriedAndNeverReportedAsARejection() throws Exception {
        UUID job = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        MODE.set(EInvoiceProperties.Mode.UNAVAILABLE);
        submit(job, tenant);
        for (int i = 0; i < 12; i++) {
            worker.run();
            NOW.updateAndGet(now -> now.plusSeconds(3600));
        }
        assertThat(CORE_CALLS).as("không biết chắc thì không báo gì").isEmpty();
        assertThat(jobStatus(job)).isEqualTo("RECEIVED 12");

        MODE.set(EInvoiceProperties.Mode.OK);
        worker.run();
        assertThat(CORE_CALLS).singleElement().asString().contains("SUCCEEDED");
    }

    @Test
    void aRejectionIsReportedAndACoreFailureIsRetried() throws Exception {
        UUID job = UUID.randomUUID();
        MODE.set(EInvoiceProperties.Mode.REJECT);
        CORE_STATUS.set(503);
        submit(job, UUID.randomUUID());
        worker.run();
        worker.run();
        assertThat(CORE_CALLS).as("chưa tới giờ thử lại").hasSize(1);
        CORE_STATUS.set(204);
        NOW.updateAndGet(now -> now.plusSeconds(31));
        worker.run();
        worker.run();
        assertThat(CORE_CALLS).hasSize(2);
        assertThat(json.readTree(CORE_CALLS.getLast()).path("outcome").asString())
                .isEqualTo("FAILED");
        assertThat(json.readTree(CORE_CALLS.getLast()).path("error").asString()).isNotBlank();
    }

    /** Hóa đơn điều chỉnh giảm: cùng dãy số, ghi âm, trỏ về hóa đơn gốc; chống trùng như hóa đơn thường. */
    @Test
    void anAdjustmentIsIssuedAsANegativeInvoiceReferringToTheOriginal() throws Exception {
        UUID job = UUID.randomUUID();
        String payload = """
                {"returnId":"0193a000-0000-7000-8000-000000000002","docNo":"TL-2026-000001","docDate":"2026-06-15",
                 "reason":"Hàng lỗi","original":{"series":"1C26TAA","number":"00000009","issuedOn":"2026-06-10","lookupCode":null},
                 "seller":{"name":"Công ty A","taxCode":"0101234567","address":null},
                 "buyer":{"name":"Khách B","taxCode":null,"address":null},
                 "lines":[{"lineNo":1,"itemCode":"HH01","itemName":"Ghế","unit":"Cái","quantity":"2.0000","amount":"200000",
                   "vatCategory":"STANDARD","vatRate":"10.0000","vatAmount":"20000"}],
                 "amount":"200000","vatAmount":"20000","totalAmount":"220000"}
                """;
        String body = "{\"jobId\":\"" + job + "\",\"jobType\":\"EINVOICE_ADJUST\",\"tenantId\":\"" + UUID.randomUUID()
                + "\",\"payload\":" + payload + "}";
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/integration/jobs")
                            .with(worker())
                            .header("Idempotency-Key", job.toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isAccepted());
            worker.run();
        }
        assertThat(CORE_CALLS).hasSize(1);
        String xml = new String(
                Base64.getDecoder()
                        .decode(json.readTree(CORE_CALLS.getFirst())
                                .path("documentBase64")
                                .asString()),
                StandardCharsets.UTF_8);
        assertThat(xml)
                .contains("<SHDCLQuan>00000009</SHDCLQuan>", "<GChu>Hàng lỗi</GChu>")
                .contains("<SLuong>-2</SLuong>", "<TgTTTBSo>-220000</TgTTTBSo>");
    }

    /** Hóa đơn thay thế: nội dung đầy đủ của hóa đơn mới, trỏ về hóa đơn cũ kèm lý do và văn bản thỏa thuận. */
    @Test
    void aReplacementIsIssuedAsAFullInvoiceReferringToTheOldOne() throws Exception {
        UUID job = UUID.randomUUID();
        String body = "{\"jobId\":\"" + job + "\",\"jobType\":\"EINVOICE_REPLACE\",\"tenantId\":\"" + UUID.randomUUID()
                + "\",\"payload\":{\"invoice\":" + payload()
                + ",\"original\":{\"series\":\"1C26TAA\",\"number\":\"00000009\",\"issuedOn\":\"2026-06-10\","
                + "\"lookupCode\":null},\"reason\":\"Sai đơn giá\",\"agreementNo\":\"TT-01\","
                + "\"agreementDate\":\"2026-06-14\"}}";
        mvc.perform(post("/api/integration/jobs")
                        .with(worker())
                        .header("Idempotency-Key", job.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted());
        worker.run();
        assertThat(CORE_CALLS).hasSize(1);
        String xml = new String(
                Base64.getDecoder()
                        .decode(json.readTree(CORE_CALLS.getFirst())
                                .path("documentBase64")
                                .asString()),
                StandardCharsets.UTF_8);
        assertThat(xml)
                .contains("<TCHDon>1</TCHDon>", "<SHDCLQuan>00000009</SHDCLQuan>")
                .contains("Lý do: Sai đơn giá. Văn bản thỏa thuận số TT-01 ngày 2026-06-14")
                .contains("<SLuong>4</SLuong>", "<TgTTTBSo>440000</TgTTTBSo>");
    }

    /** Gateway chết sau khi nhà cung cấp đã phát hành mà chưa kịp ghi: gọi lại cùng khóa trả đúng hóa đơn cũ. */
    @Test
    void theProviderReturnsTheSameInvoiceForTheSameKey() {
        UUID key = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        EInvoiceIssueRequest request = json.readValue(payload(), EInvoiceIssueRequest.class);
        var first = (EInvoiceProvider.Outcome.Issued) provider.issue(key, tenant, request);
        var second = (EInvoiceProvider.Outcome.Issued) provider.issue(key, tenant, request);
        assertThat(second.invoice()).isEqualTo(first.invoice());
        assertThat(second.document()).isEqualTo(first.document());
        assertThat(issuedCount(tenant)).isEqualTo(1);
    }

    @Test
    void onlyTheCoreWorkerClientCanSubmitJobs() throws Exception {
        UUID job = UUID.randomUUID();
        String body = body(job, UUID.randomUUID(), "EINVOICE_ISSUE");
        mvc.perform(post("/api/integration/jobs")
                        .header("Idempotency-Key", job.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/integration/jobs")
                        .with(jwt())
                        .header("Idempotency-Key", job.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/integration/jobs").with(worker())).andExpect(status().isForbidden());
        mvc.perform(post("/api/integration/jobs")
                        .with(worker())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/integration/jobs")
                        .with(worker())
                        .header("Idempotency-Key", job.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(job, UUID.randomUUID(), "BANK_TRANSFER")))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    private void submit(UUID job, UUID tenant) throws Exception {
        mvc.perform(post("/api/integration/jobs")
                        .with(worker())
                        .header("Idempotency-Key", job.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(job, tenant, "EINVOICE_ISSUE")))
                .andExpect(status().isAccepted());
    }

    private static String body(UUID job, UUID tenant, String type) {
        return "{\"jobId\":\"" + job + "\",\"jobType\":\"" + type + "\",\"tenantId\":\"" + tenant + "\",\"payload\":"
                + payload() + "}";
    }

    /** Như lõi gửi: số tiền là chuỗi. */
    private static String payload() {
        return """
                {"invoiceId":"0193a000-0000-7000-8000-000000000001","docNo":"HDB-2026-000001","docDate":"2026-06-15",
                 "seller":{"name":"Công ty A","taxCode":"0101234567","address":null},
                 "buyer":{"name":"Khách B","taxCode":null,"address":"Hà Nội"},
                 "lines":[{"lineNo":1,"itemCode":"HH01","itemName":"Ghế <G01> & phụ kiện","unit":"Cái","quantity":"4.0000",
                   "unitPrice":"100000.0000","amount":"400000","vatCategory":"STANDARD","vatRate":"10.0000","vatAmount":"40000"}],
                 "amount":"400000","vatAmount":"40000","totalAmount":"440000"}
                """;
    }

    private long issuedCount(UUID tenant) {
        return jdbc.sql("select count(*) from gw.simulated_invoice where tenant_id = :t")
                .param("t", tenant)
                .query(Long.class)
                .single();
    }

    private String jobStatus(UUID job) {
        return jdbc.sql("select status || ' ' || attempts from gw.einvoice_job where id = :id")
                .param("id", job)
                .query(String.class)
                .single();
    }
}
