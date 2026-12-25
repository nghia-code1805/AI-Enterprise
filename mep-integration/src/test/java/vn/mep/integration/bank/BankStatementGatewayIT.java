package vn.mep.integration.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
import vn.mep.contracts.integration.BankStatementFetchRequest;
import vn.mep.contracts.integration.BankStatementFetched;
import vn.mep.integration.job.GatewayJobTestSupport;

/**
 * Đường lấy sao kê của gateway trên PostgreSQL thật với lõi giả (thiết kế GĐ 5 lát 2 mục 6): nhận việc một lần dù gửi lại, ngân hàng im lặng
 * mãi thì báo thất bại, lõi chưa nhận được thì báo lại, và gateway không giữ giao dịch nào.
 */
@SpringBootTest(
        properties = {"spring.flyway.enabled=true", "management.health.db.enabled=true", "mep.bank.provider=switchable"
        })
@AutoConfigureMockMvc
class BankStatementGatewayIT extends GatewayJobTestSupport {

    private static final AtomicReference<BankProperties.Mode> MODE = new AtomicReference<>(BankProperties.Mode.OK);
    private static final AtomicInteger CALLS = new AtomicInteger();

    /** Bản giả lập thật với chế độ đổi được lúc chạy. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Beans {

        @Bean
        BankProvider switchableBank() {
            return (tenantId, request) -> {
                CALLS.incrementAndGet();
                return new SimulatedBankProvider(
                                new BankProperties("simulated", new BankProperties.Simulated(MODE.get())))
                        .fetchStatement(tenantId, request);
            };
        }
    }

    @Autowired
    BankStatementWorker worker;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void reset() {
        MODE.set(BankProperties.Mode.OK);
        CALLS.set(0);
    }

    @Test
    void aStatementIsFetchedOnceAndReportedToTheCore() throws Exception {
        UUID job = UUID.randomUUID();
        submit(job);
        submit(job);
        worker.run();
        submit(job);
        worker.run();

        assertThat(CORE_CALLS).as("một việc báo một lần").hasSize(1);
        JsonNode result = json.readTree(CORE_CALLS.getFirst());
        assertThat(result.path("outcome").asString()).isEqualTo("SUCCEEDED");
        assertThat(result.has("einvoice")).isFalse();
        JsonNode statement = result.path("bankStatement");
        assertThat(statement.path("lines").size())
                .as("ba ngày, mỗi ngày hai giao dịch")
                .isEqualTo(6);
        assertThat(statement.path("lines").path(0).path("bankRef").asString()).isEqualTo("GL2026050101");
        assertThat(new BigDecimal(statement.path("closingBalance").asString())
                        .subtract(
                                new BigDecimal(statement.path("openingBalance").asString())))
                .isEqualByComparingTo("3000000");
        assertThat(log(job)).doesNotContain("1234567890", "GIA LAP").contains("6 giao dịch");
    }

    @Test
    void aSilentBankIsAskedAgainThenReportedAsFailed() throws Exception {
        UUID job = UUID.randomUUID();
        MODE.set(BankProperties.Mode.UNAVAILABLE);
        submit(job);
        worker.run();
        worker.run();
        assertThat(CALLS).as("chưa tới giờ hỏi lại").hasValue(1);
        for (int i = 0; i < BankStatementWorker.MAX_PROVIDER_FAILURES; i++) {
            assertThat(CORE_CALLS).hasSize(i < BankStatementWorker.MAX_PROVIDER_FAILURES - 1 ? 0 : 1);
            NOW.updateAndGet(now -> now.plusSeconds(3600));
            worker.run();
        }
        assertThat(CALLS).hasValue(BankStatementWorker.MAX_PROVIDER_FAILURES);
        JsonNode result = json.readTree(CORE_CALLS.getFirst());
        assertThat(result.path("outcome").asString()).isEqualTo("FAILED");
        assertThat(result.path("error").asString()).isEqualTo(BankStatementWorker.NO_ANSWER);
    }

    @Test
    void aCoreFailureIsRetriedAndARejectionKeepsItsReason() throws Exception {
        UUID job = UUID.randomUUID();
        MODE.set(BankProperties.Mode.REJECT);
        CORE_STATUS.set(503);
        submit(job);
        worker.run();
        worker.run();
        assertThat(CORE_CALLS).hasSize(1);
        CORE_STATUS.set(204);
        NOW.updateAndGet(now -> now.plusSeconds(31));
        worker.run();
        worker.run();
        assertThat(CORE_CALLS).hasSize(2);
        assertThat(json.readTree(CORE_CALLS.getLast()).path("error").asString()).contains("từ chối mọi yêu cầu");
    }

    /** Hai khoảng ngày liền nhau có số dư nối tiếp, hỏi lại ra đúng sao kê cũ. */
    @Test
    void theSimulatedBankIsConsistent() {
        BankStatementFetched may = simulated("2026-05-01", "2026-05-31");
        BankStatementFetched june = simulated("2026-06-01", "2026-06-02");
        assertThat(june.openingBalance()).isEqualByComparingTo(may.closingBalance());
        assertThat(simulated("2026-05-01", "2026-05-31")).isEqualTo(may);
    }

    private static BankStatementFetched simulated(String from, String to) {
        var outcome = new SimulatedBankProvider(
                        new BankProperties("simulated", new BankProperties.Simulated(BankProperties.Mode.OK)))
                .fetchStatement(
                        UUID.randomUUID(),
                        new BankStatementFetchRequest(
                                UUID.randomUUID(), null, "1", LocalDate.parse(from), LocalDate.parse(to)));
        return ((BankProvider.Outcome.Fetched) outcome).statement();
    }

    private void submit(UUID job) throws Exception {
        mvc.perform(post("/api/integration/jobs")
                        .with(worker())
                        .header("Idempotency-Key", job.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + job + "\",\"jobType\":\"BANK_STATEMENT_FETCH\",\"tenantId\":\""
                                + UUID.randomUUID() + "\",\"payload\":{\"cashAccountId\":\"" + UUID.randomUUID()
                                + "\",\"bankName\":\"BIDV\",\"accountNo\":\"1234567890\",\"periodFrom\":\"2026-05-01\","
                                + "\"periodTo\":\"2026-05-03\"}}"))
                .andExpect(status().isAccepted());
    }

    private String log(UUID job) {
        return String.join(
                "\n",
                jdbc.sql("select step || ' ' || outcome || ' ' || coalesce(detail, '') from gw.exchange_log"
                                + " where job_id = :id order by id")
                        .param("id", job)
                        .query(String.class)
                        .list());
    }
}
