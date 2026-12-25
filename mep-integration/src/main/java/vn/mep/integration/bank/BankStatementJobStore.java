package vn.mep.integration.bank;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.contracts.integration.IntegrationOutcome;
import vn.mep.integration.job.ExchangeLog;
import vn.mep.integration.job.JobReceiver;

/**
 * Việc lấy sao kê ở database của gateway. Giữ việc như hóa đơn điện tử: đẩy {@code next_attempt_at} tới hết hạn giữ trong một transaction
 * ngắn. Không lưu sao kê: báo lõi không được thì lần sau hỏi lại ngân hàng.
 */
@Component
class BankStatementJobStore implements JobReceiver {

    /** Hạn giữ một việc: dài hơn nhiều lần timeout của một lần gọi. */
    static final Duration LEASE = Duration.ofMinutes(5);

    private final JdbcClient jdbc;
    private final Clock clock;
    private final ExchangeLog log;

    BankStatementJobStore(JdbcClient jdbc, Clock clock, ExchangeLog log) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.log = log;
    }

    /**
     * Một việc cần làm.
     *
     * @param attempts         số lần đã nhận việc, kể cả lần này
     * @param providerFailures số lần ngân hàng đã không trả lời
     */
    record Claimed(UUID id, UUID tenantId, String payload, int attempts, int providerFailures) {}

    @Override
    public Set<String> jobTypes() {
        return Set.of(IntegrationJobTypes.BANK_STATEMENT_FETCH);
    }

    @Override
    @Transactional
    public boolean receive(UUID id, UUID tenantId, String jobType, String payload) {
        int inserted = jdbc.sql("""
                        insert into gw.bank_statement_job
                            (id, tenant_id, payload, attempts, provider_failures, next_attempt_at, received_at)
                        values (:id, :tenant, cast(:payload as jsonb), 0, 0, :now, :now)
                        on conflict (id) do nothing
                        """)
                .param("id", id)
                .param("tenant", tenantId)
                .param("payload", payload)
                .param("now", at(Duration.ZERO))
                .update();
        log.write(id, "RECEIVED", inserted == 1 ? "NEW" : "DUPLICATE", null);
        return inserted == 1;
    }

    @Transactional
    Optional<Claimed> claim() {
        return jdbc.sql("""
                        update gw.bank_statement_job set attempts = attempts + 1, next_attempt_at = :lease
                         where id = (select id from gw.bank_statement_job
                                      where reported_at is null and next_attempt_at <= :now
                                      order by next_attempt_at, id limit 1 for update skip locked)
                        returning id, tenant_id, payload::text as payload, attempts, provider_failures
                        """)
                .param("lease", at(LEASE))
                .param("now", at(Duration.ZERO))
                .query((rs, row) -> new Claimed(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("payload"),
                        rs.getInt("attempts"),
                        rs.getInt("provider_failures")))
                .optional();
    }

    /** Ngân hàng không trả lời: đếm và hỏi lại sau {@code delay}. */
    @Transactional
    void providerFailed(UUID id, String error, Duration delay) {
        jdbc.sql("""
                        update gw.bank_statement_job
                           set provider_failures = provider_failures + 1, next_attempt_at = :next, last_error = :error
                         where id = :id and reported_at is null
                        """)
                .param("next", at(delay))
                .param("error", ExchangeLog.truncate(error))
                .param("id", id)
                .update();
        log.write(id, "PROVIDER", "ERROR", error);
    }

    /** Lõi chưa nhận được kết quả: làm lại sau {@code delay}. */
    @Transactional
    void callbackFailed(UUID id, String error, Duration delay) {
        jdbc.sql("""
                        update gw.bank_statement_job set next_attempt_at = :next, last_error = :error
                         where id = :id and reported_at is null
                        """)
                .param("next", at(delay))
                .param("error", ExchangeLog.truncate(error))
                .param("id", id)
                .update();
        log.write(id, "CALLBACK", "ERROR", error);
    }

    /** Lõi đã nhận kết quả. */
    @Transactional
    void reported(UUID id, IntegrationOutcome outcome, String detail) {
        jdbc.sql("""
                        update gw.bank_statement_job set outcome = :outcome, reported_at = :now, last_error = null
                         where id = :id and reported_at is null
                        """)
                .param("outcome", outcome.name())
                .param("now", at(Duration.ZERO))
                .param("id", id)
                .update();
        log.write(id, "CALLBACK", "ACCEPTED", detail);
    }

    private Timestamp at(Duration fromNow) {
        return Timestamp.from(clock.instant().plus(fromNow));
    }
}
