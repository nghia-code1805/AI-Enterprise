package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.integration.IntegrationDispatchJob;
import vn.mep.platform.internal.integration.IntegrationResultJob;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.testsupport.StubIntegrationGateway;
import vn.mep.testsupport.TenantFixtures;

/**
 * Lấy sao kê từ ngân hàng (thiết kế GĐ 5 lát 2 mục 6) trên PostgreSQL thật với gateway giả: yêu cầu và việc tích hợp ghi cùng nhau, kết quả
 * đi qua đúng đường nạp sao kê, và mọi lý do không nhập được nằm ở yêu cầu.
 */
class FinanceBankStatementFetchIT extends BankStatementTestSupport {

    private static final String REQUESTS = "/api/bank-statement-requests";

    @Autowired
    IntegrationDispatchJob dispatchJob;

    @Autowired
    IntegrationResultJob resultJob;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void aFetchedStatementGoesThroughTheNormalImport() throws Exception {
        Company c = company();
        UUID request = request(c, "2026-05-01", "2026-05-31");
        dispatchJob.run();

        StubIntegrationGateway.Received sent =
                StubIntegrationGateway.receivedFrom(c.tenant()).getFirst();
        assertThat(sent.body())
                .contains("\"jobType\":\"BANK_STATEMENT_FETCH\"")
                .contains(
                        "\"accountNo\":\"1234567890\"", "\"periodFrom\":\"2026-05-01\"", "\"periodTo\":\"2026-05-31\"");
        assertThat(sent.idempotencyKey()).isEqualTo(job(c, request).toString());

        result(
                c,
                request,
                fetched(
                        "1000000",
                        "1300000",
                        line("2026-05-04", "IN", 500000, "FT1"),
                        line("2026-05-05", "OUT", 200000, "FT2")));
        String statement = json.readTree(show(c, request)
                        .andExpect(jsonPath("$.status").value("DONE"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("statementId")
                .asString();
        mvc.perform(get(STATEMENTS + "/" + statement).with(c.asAccountant()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statementNo").value("NH-20260501-20260531"))
                .andExpect(jsonPath("$.closingBalance").value("1300000"))
                .andExpect(jsonPath("$.unmatchedCount").value(2));
        assertThat(feedCount(c, statement)).isEqualTo(1);

        UUID again = request(c, "2026-05-05", "2026-05-06");
        dispatchJob.run();
        result(c, again, fetched("1500000", "1300000", line("2026-05-05", "OUT", 200000, "FT2")));
        show(c, again)
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("FT2")))
                .andExpect(jsonPath("$.statementId").doesNotExist());
        assertThat(jobStatus(c, again))
                .as("ngân hàng đã trả lời, việc tích hợp là xong")
                .isEqualTo("SUCCEEDED");
        mvc.perform(get(REQUESTS).param("cashAccountId", c.bank().toString()).with(c.asAccountant()))
                .andExpect(jsonPath("$.totalItems").value(2));
    }

    @Test
    void anythingThatCannotBeImportedIsExplainedOnTheRequest() throws Exception {
        Company c = company();
        UUID unbalanced = request(c, "2026-05-01", "2026-05-02");
        UUID outside = request(c, "2026-05-03", "2026-05-04");
        UUID broken = request(c, "2026-05-05", "2026-05-06");
        UUID quiet = request(c, "2026-05-07", "2026-05-08");
        UUID rejected = request(c, "2026-05-09", "2026-05-10");
        dispatchJob.run();
        result(c, unbalanced, fetched("0", "1", line("2026-05-01", "IN", 500, "A1")));
        result(c, outside, fetched("0", "500", line("2026-05-09", "IN", 500, "A2")));
        result(
                c,
                broken,
                "{\"outcome\":\"SUCCEEDED\",\"bankStatement\":{\"openingBalance\":0,\"closingBalance\":0,\"lines\":[{}]}}");
        result(c, quiet, fetched("700", "700"));
        result(c, rejected, "{\"outcome\":\"FAILED\",\"error\":\"Tài khoản chưa đăng ký dịch vụ.\"}");

        failed(c, unbalanced, "không khớp");
        failed(c, outside, "ngoài kỳ");
        failed(c, broken, "thiếu ngày");
        failed(c, rejected, "chưa đăng ký");
        show(c, quiet)
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.statementId").doesNotExist());
        mvc.perform(get(STATEMENTS).with(c.asAccountant()))
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    /** Giao dịch không có số tham chiếu thì không biết đã nhập chưa: kỳ không được chồng, như khi nạp từ tệp. */
    @Test
    void transactionsWithoutAReferenceMayNotOverlap() throws Exception {
        Company c = company();
        UUID first = request(c, "2026-05-01", "2026-05-10");
        UUID second = request(c, "2026-05-10", "2026-05-20");
        dispatchJob.run();
        result(c, first, fetched("0", "500", line("2026-05-10", "IN", 500, null)));
        result(c, second, fetched("0", "500", line("2026-05-10", "IN", 500, "B1")));
        show(c, first).andExpect(jsonPath("$.status").value("DONE"));
        failed(c, second, "chồng lên");
    }

    @Test
    void anUnreachableGatewayFailsTheRequestAndALateAnswerStillCounts() throws Exception {
        Company c = company();
        UUID request = request(c, "2026-05-01", "2026-05-02");
        StubIntegrationGateway.respond(c.tenant(), 503);
        for (int i = 0; i < 6; i++) {
            dispatchJob.run();
            clock.advance(Duration.ofMinutes(31));
        }
        failed(c, request, "Chưa gửi được");
        result(c, request, fetched("0", "500", line("2026-05-01", "IN", 500, "C1")));
        show(c, request)
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void onlyPastDaysOfAWorkingBankAccountCanBeRequested() throws Exception {
        Company c = company();
        String path = "MEP-API-VALIDATION";
        send(c, c.bank(), "2026-05-31", "2026-06-01")
                .andExpect(jsonPath("$.code").value(path));
        send(c, c.bank(), "2026-05-31", "2026-05-30")
                .andExpect(jsonPath("$.code").value(path));
        send(c, c.bank(), "2026-04-30", "2026-05-31")
                .andExpect(jsonPath("$.code").value(path));
        for (UUID account : List.of(c.cashBox(), UUID.randomUUID())) {
            send(c, account, "2026-05-01", "2026-05-02")
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        }
        mvc.perform(postJson(REQUESTS, body(c.bank(), "2026-05-01", "2026-05-02"))
                        .with(c.as("finance.bank-statement:read")))
                .andExpect(status().isForbidden());
        UUID request = request(c, "2026-05-01", "2026-05-02");
        mvc.perform(get(REQUESTS + "/" + request).with(company().asAccountant()))
                .andExpect(status().isNotFound());
        mvc.perform(get(REQUESTS + "/" + request).with(c.as("finance.receipt:read")))
                .andExpect(status().isForbidden());
    }

    private UUID request(Company c, String from, String to) throws Exception {
        return UUID.fromString(idOf(send(c, c.bank(), from, to)
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn()));
    }

    private ResultActions send(Company c, UUID account, String from, String to) throws Exception {
        return mvc.perform(postJson(REQUESTS, body(account, from, to)).with(c.asAccountant()));
    }

    private static String body(UUID account, String from, String to) {
        return "{\"cashAccountId\":\"" + account + "\",\"periodFrom\":\"" + from + "\",\"periodTo\":\"" + to + "\"}";
    }

    private ResultActions show(Company c, UUID request) throws Exception {
        return mvc.perform(get(REQUESTS + "/" + request).with(c.asAccountant())).andExpect(status().isOk());
    }

    private void failed(Company c, UUID request, String reason) throws Exception {
        show(c, request)
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString(reason)));
    }

    /** Gateway báo kết quả bằng token dịch vụ, rồi core-worker áp. */
    private void result(Company c, UUID request, String body) throws Exception {
        mvc.perform(postJson("/api/integration/jobs/" + job(c, request) + "/result", body)
                        .with(authentication(new MepAuthenticationToken(
                                new ServiceClient("mep-integration", Set.of("integration.callback:write"))))))
                .andExpect(status().isNoContent());
        resultJob.run();
    }

    private static String fetched(String opening, String closing, String... lines) {
        return "{\"outcome\":\"SUCCEEDED\",\"bankStatement\":{\"openingBalance\":" + opening + ",\"closingBalance\":"
                + closing + ",\"lines\":[" + String.join(",", lines) + "]}}";
    }

    private static String line(
            String date, String direction, int amount, @org.jspecify.annotations.Nullable String ref) {
        return "{\"txDate\":\"" + date + "\",\"direction\":\"" + direction + "\",\"amount\":" + amount
                + ",\"description\":\"GIAO DICH\"" + (ref == null ? "" : ",\"bankRef\":\"" + ref + "\"") + "}";
    }

    private UUID job(Company c, UUID request) {
        return UUID.fromString(jobColumn(c, request, "id::text"));
    }

    private String jobStatus(Company c, UUID request) {
        return jobColumn(c, request, "status");
    }

    private String jobColumn(Company c, UUID request, String column) {
        return Objects.requireNonNull(TenantFixtures.asTenant(
                c.tenant(),
                () -> tx.execute(
                        status -> jdbc.sql("select " + column + " from plt.integration_job where source_doc_id = :id")
                                .param("id", request)
                                .query(String.class)
                                .single())));
    }
}
