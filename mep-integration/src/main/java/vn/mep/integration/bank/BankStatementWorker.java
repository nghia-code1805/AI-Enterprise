package vn.mep.integration.bank;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.contracts.integration.BankStatementFetchRequest;
import vn.mep.contracts.integration.BankStatementFetched;
import vn.mep.contracts.integration.IntegrationResultRequest;
import vn.mep.integration.bank.BankStatementJobStore.Claimed;
import vn.mep.integration.core.CoreApiClient;
import vn.mep.integration.job.JobRetry;

/**
 * Lấy sao kê rồi báo về lõi. Vì chỉ đọc, ngân hàng không trả lời {@value #MAX_PROVIDER_FAILURES} lần (khoảng tám phút) thì báo thất bại để
 * người dùng biết mà nạp tệp; khác hóa đơn điện tử, nơi "không biết chắc" không bao giờ được báo là thất bại.
 */
@Component
public class BankStatementWorker {

    static final int MAX_PROVIDER_FAILURES = 5;

    static final String NOT_CONNECTED = "Cổng tích hợp chưa nối với ngân hàng nào. Nạp sao kê từ tệp.";
    static final String NO_ANSWER = "Ngân hàng không trả lời sau nhiều lần hỏi. Thử lại sau, hoặc nạp sao kê từ tệp.";

    /** Số việc tối đa của một lần chạy. */
    private static final int MAX_PER_RUN = 50;

    private static final Logger log = LoggerFactory.getLogger(BankStatementWorker.class);

    private final BankStatementJobStore store;
    private final @Nullable BankProvider provider;
    private final CoreApiClient core;
    private final JsonMapper json;

    BankStatementWorker(
            BankStatementJobStore store, ObjectProvider<BankProvider> provider, CoreApiClient core, JsonMapper json) {
        this.store = store;
        this.provider = provider.getIfAvailable();
        this.core = core;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${mep.bank.poll-interval:5s}")
    public void run() {
        try {
            for (int i = 0; i < MAX_PER_RUN; i++) {
                Optional<Claimed> claimed = store.claim();
                if (claimed.isEmpty()) {
                    return;
                }
                process(claimed.get());
            }
        } catch (RuntimeException e) {
            log.error("Lần chạy lấy sao kê lỗi, chạy lại ở lần sau", e);
        }
    }

    private void process(Claimed job) {
        IntegrationResultRequest result = fetch(job);
        if (result == null) {
            return;
        }
        try {
            core.sendIntegrationResult(job.id(), result);
        } catch (RuntimeException e) {
            log.warn("Báo kết quả việc {} về lõi (lần {}) lỗi", job.id(), job.attempts(), e);
            store.callbackFailed(job.id(), JobRetry.describe(e), JobRetry.backoff(job.attempts()));
            return;
        }
        BankStatementFetched statement = result.bankStatement();
        store.reported(
                job.id(),
                result.outcome(),
                statement == null
                        ? String.valueOf(result.error())
                        : statement.lines().size() + " giao dịch");
    }

    /** Kết quả để báo lõi, hoặc {@code null} khi ngân hàng chưa trả lời và việc đã được hẹn hỏi lại. */
    private @Nullable IntegrationResultRequest fetch(Claimed job) {
        if (provider == null) {
            return IntegrationResultRequest.failed(NOT_CONNECTED);
        }
        BankStatementFetchRequest request;
        try {
            request = json.readValue(job.payload(), BankStatementFetchRequest.class);
        } catch (JacksonException e) {
            log.error("Nội dung việc {} không đọc được", job.id(), e);
            return IntegrationResultRequest.failed("Yêu cầu gửi sang cổng tích hợp không đọc được.");
        }
        BankProvider.Outcome outcome;
        try {
            outcome = provider.fetchStatement(job.tenantId(), request);
        } catch (RuntimeException e) {
            int failures = job.providerFailures() + 1;
            log.warn("Ngân hàng chưa trả lời việc {} (lần {})", job.id(), failures, e);
            if (failures >= MAX_PROVIDER_FAILURES) {
                return IntegrationResultRequest.failed(NO_ANSWER);
            }
            store.providerFailed(job.id(), JobRetry.describe(e), JobRetry.backoff(failures));
            return null;
        }
        return switch (outcome) {
            case BankProvider.Outcome.Rejected rejected -> IntegrationResultRequest.failed(rejected.reason());
            case BankProvider.Outcome.Fetched fetched
            when fetched.statement().lines().size() > BankStatementFetched.MAX_LINES ->
                IntegrationResultRequest.failed("Khoảng ngày này có hơn " + BankStatementFetched.MAX_LINES
                        + " giao dịch. Chọn khoảng ngày ngắn hơn.");
            case BankProvider.Outcome.Fetched fetched -> IntegrationResultRequest.fetched(fetched.statement());
        };
    }
}
