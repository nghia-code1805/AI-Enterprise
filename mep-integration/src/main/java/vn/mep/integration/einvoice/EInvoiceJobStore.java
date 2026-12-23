package vn.mep.integration.einvoice;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssued;

/**
 * Việc hóa đơn điện tử ở database của gateway. Nhận việc để làm là đẩy {@code next_attempt_at} tới hết hạn giữ trong một transaction
 * ngắn: bản gateway chết giữa chừng thì việc tự được nhận lại, và hai bản không làm cùng một việc. Mỗi hàm một transaction; gọi HTTP
 * luôn ở ngoài.
 */
@Component
class EInvoiceJobStore {

    /** Hạn giữ một việc: dài hơn nhiều lần timeout của một lần gọi. */
    static final Duration LEASE = Duration.ofMinutes(5);

    private static final int ERROR_MAX_LENGTH = 500;

    private final JdbcClient jdbc;
    private final Clock clock;

    EInvoiceJobStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Việc cần gọi nhà cung cấp. */
    record ToIssue(UUID id, UUID tenantId, String jobType, String payload, int attempts) {}

    /** Việc đã có kết quả, cần báo lõi. */
    record ToReport(
            UUID id,
            int attempts,
            @Nullable EInvoiceIssued invoice,
            byte @Nullable [] document,
            @Nullable String rejectReason) {}

    /** Nhận một việc từ lõi; {@code false} khi đã có (gửi lại), nội dung lần đầu được giữ. */
    @Transactional
    boolean receive(UUID id, UUID tenantId, String jobType, String payload) {
        int inserted = jdbc.sql("""
                        insert into gw.einvoice_job
                            (id, tenant_id, job_type, payload, status, attempts, next_attempt_at, received_at)
                        values (:id, :tenant, :type, cast(:payload as jsonb), 'RECEIVED', 0, :now, :now)
                        on conflict (id) do nothing
                        """)
                .param("id", id)
                .param("tenant", tenantId)
                .param("type", jobType)
                .param("payload", payload)
                .param("now", now())
                .update();
        log(id, "RECEIVED", inserted == 1 ? "NEW" : "DUPLICATE", null);
        return inserted == 1;
    }

    @Transactional
    Optional<ToIssue> claimToIssue() {
        return jdbc.sql(claim("status = 'RECEIVED'")
                        + " returning id, tenant_id, job_type, payload::text as payload, attempts")
                .param("lease", lease())
                .param("now", now())
                .query((rs, row) -> new ToIssue(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("job_type"),
                        rs.getString("payload"),
                        rs.getInt("attempts")))
                .optional();
    }

    @Transactional
    Optional<ToReport> claimToReport() {
        return jdbc.sql(claim("status <> 'RECEIVED' and reported_at is null")
                        + " returning id, attempts, series, number, issued_on, lookup_code, document, reject_reason")
                .param("lease", lease())
                .param("now", now())
                .query((rs, row) -> {
                    String number = rs.getString("number");
                    LocalDate issuedOn =
                            number == null ? null : rs.getDate("issued_on").toLocalDate();
                    return new ToReport(
                            rs.getObject("id", UUID.class),
                            rs.getInt("attempts"),
                            number == null || issuedOn == null
                                    ? null
                                    : new EInvoiceIssued(
                                            rs.getString("series"), number, issuedOn, rs.getString("lookup_code")),
                            rs.getBytes("document"),
                            rs.getString("reject_reason"));
                })
                .optional();
    }

    @Transactional
    void issued(UUID id, EInvoiceIssued invoice, byte[] document) {
        jdbc.sql("""
                        update gw.einvoice_job
                           set status = 'ISSUED', attempts = 0, next_attempt_at = :now, last_error = null, series = :series,
                               number = :number, issued_on = :issuedOn, lookup_code = cast(:lookup as text),
                               document = :document
                         where id = :id and status = 'RECEIVED'
                        """)
                .param("now", now())
                .param("series", invoice.series())
                .param("number", invoice.number())
                .param("issuedOn", Date.valueOf(invoice.issuedOn()))
                .param("lookup", invoice.lookupCode())
                .param("document", document)
                .param("id", id)
                .update();
        log(id, "PROVIDER", "ISSUED", invoice.series() + "-" + invoice.number());
    }

    @Transactional
    void rejected(UUID id, String reason) {
        jdbc.sql("""
                        update gw.einvoice_job
                           set status = 'REJECTED', attempts = 0, next_attempt_at = :now, last_error = null,
                               reject_reason = :reason
                         where id = :id and status = 'RECEIVED'
                        """)
                .param("now", now())
                .param("reason", truncate(reason))
                .param("id", id)
                .update();
        log(id, "PROVIDER", "REJECTED", reason);
    }

    @Transactional
    void reported(UUID id) {
        jdbc.sql(
                        "update gw.einvoice_job set reported_at = :now, last_error = null where id = :id and reported_at is null")
                .param("now", now())
                .param("id", id)
                .update();
        log(id, "CALLBACK", "ACCEPTED", null);
    }

    /** Bước hiện tại lỗi: thử lại sau {@code delay}. */
    @Transactional
    void retryLater(UUID id, String step, String error, Duration delay) {
        jdbc.sql("""
                        update gw.einvoice_job set next_attempt_at = :next, last_error = :error
                         where id = :id and reported_at is null
                        """)
                .param("next", Timestamp.from(clock.instant().plus(delay)))
                .param("error", truncate(error))
                .param("id", id)
                .update();
        log(id, step, "ERROR", error);
    }

    private static String claim(String condition) {
        return "update gw.einvoice_job set attempts = attempts + 1, next_attempt_at = :lease"
                + " where id = (select id from gw.einvoice_job where " + condition + " and next_attempt_at <= :now"
                + " order by next_attempt_at, id limit 1 for update skip locked)";
    }

    private void log(UUID jobId, String step, String outcome, @Nullable String detail) {
        jdbc.sql("""
                        insert into gw.exchange_log (job_id, step, outcome, detail, logged_at)
                        values (:job, :step, :outcome, cast(:detail as text), :now)
                        """)
                .param("job", jobId)
                .param("step", step)
                .param("outcome", outcome)
                .param("detail", detail == null ? null : truncate(detail))
                .param("now", now())
                .update();
    }

    private static String truncate(String text) {
        return text.length() <= ERROR_MAX_LENGTH ? text : text.substring(0, ERROR_MAX_LENGTH);
    }

    private Timestamp lease() {
        return Timestamp.from(clock.instant().plus(LEASE));
    }

    private Timestamp now() {
        Instant instant = clock.instant();
        return Timestamp.from(instant);
    }
}
