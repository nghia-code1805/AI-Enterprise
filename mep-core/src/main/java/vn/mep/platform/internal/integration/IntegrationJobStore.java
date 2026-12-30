package vn.mep.platform.internal.integration;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đọc và ghi {@code plt.integration_job}, {@code plt.integration_result} của tenant hiện tại bằng JDBC. Mọi hàm chạy trong transaction
 * của người gọi. Đổi trạng thái luôn kèm điều kiện trạng thái cũ, nên worker chậm không ghi đè kết quả đã áp.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class IntegrationJobStore {

    static final int ERROR_MAX_LENGTH = 500;

    private final JdbcClient jdbc;
    private final Clock clock;

    IntegrationJobStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Một việc vừa được nhận để gửi. */
    record ClaimedJob(UUID id, String jobType, UUID sourceDocId, String payload, int attempts) {}

    /** Việc nguồn của một kết quả. */
    record JobRef(UUID id, String jobType, String sourceDocType, UUID sourceDocId, IntegrationJobStatus status) {}

    /** Một kết quả chưa áp, đã khóa dòng. */
    record StoredResult(
            UUID jobId,
            boolean succeeded,
            @Nullable String error,
            @Nullable String data,
            byte @Nullable [] document,
            @Nullable String sha256) {}

    /** Số việc theo loại và trạng thái. */
    record JobCount(String jobType, IntegrationJobStatus status, long count) {}

    UUID insert(String jobType, String sourceDocType, UUID sourceDocId, String payload) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        insert into plt.integration_job
                            (id, tenant_id, job_type, source_doc_type, source_doc_id, payload, status, attempts,
                             next_attempt_at, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :type, :docType, :docId, cast(:payload as jsonb), 'PENDING', 0,
                                :now, 0, :now, :user, :now, :user)
                        """)
                .param("id", id)
                .param("tenant", TenantContext.requireTenantId())
                .param("type", jobType)
                .param("docType", sourceDocType)
                .param("docId", sourceDocId)
                .param("payload", payload)
                .param("now", now())
                .param("user", user())
                .update();
        return id;
    }

    /** Khóa dòng việc ({@code FOR UPDATE}). */
    Optional<JobRef> lock(UUID jobId) {
        return jdbc.sql("""
                        select id, job_type, source_doc_type, source_doc_id, status
                        from plt.integration_job where id = :id for update
                        """)
                .param("id", jobId)
                .query((rs, row) -> new JobRef(
                        rs.getObject("id", UUID.class),
                        rs.getString("job_type"),
                        rs.getString("source_doc_type"),
                        rs.getObject("source_doc_id", UUID.class),
                        IntegrationJobStatus.valueOf(rs.getString("status"))))
                .optional();
    }

    /**
     * Nhận một việc đến hạn: {@code PENDING}, hoặc {@code SENDING} đã quá hạn giữ (worker chết giữa chừng). Việc đã có kết quả thì bỏ
     * qua. {@code SKIP LOCKED} để hai worker không chờ nhau.
     *
     * @param leaseUntil quá mốc này mà chưa ghi kết quả gửi thì việc được nhận lại
     */
    Optional<ClaimedJob> claimNext(Instant leaseUntil) {
        return jdbc.sql("""
                        update plt.integration_job
                           set status = 'SENDING', attempts = attempts + 1, next_attempt_at = :lease,
                               version = version + 1, updated_at = :now, updated_by = :user
                         where id = (select j.id from plt.integration_job j
                                      where j.status in ('PENDING', 'SENDING') and j.next_attempt_at <= :now
                                        and not exists (select 1 from plt.integration_result r where r.job_id = j.id)
                                      order by j.next_attempt_at, j.id
                                      limit 1
                                      for update skip locked)
                        returning id, job_type, source_doc_id, payload::text as payload, attempts
                        """)
                .param("lease", Timestamp.from(leaseUntil))
                .param("now", now())
                .param("user", user())
                .query((rs, row) -> new ClaimedJob(
                        rs.getObject("id", UUID.class),
                        rs.getString("job_type"),
                        rs.getObject("source_doc_id", UUID.class),
                        rs.getString("payload"),
                        rs.getInt("attempts")))
                .optional();
    }

    /** Có việc đến hạn chưa gửi không (khi worker chưa cấu hình đường sang gateway). */
    boolean hasDue() {
        return jdbc.sql("""
                        select exists (select 1 from plt.integration_job
                                        where status in ('PENDING', 'SENDING') and next_attempt_at <= :now)
                        """).param("now", now()).query(Boolean.class).single();
    }

    void markSent(UUID jobId) {
        changeSending(jobId, IntegrationJobStatus.SENT, null, clock.instant());
    }

    void markRetry(UUID jobId, String error, Instant nextAttemptAt) {
        changeSending(jobId, IntegrationJobStatus.PENDING, error, nextAttemptAt);
    }

    /** Đặt lại việc chưa có kết quả nào để gửi từ đầu. */
    void requeue(UUID jobId) {
        jdbc.sql("""
                        update plt.integration_job
                           set status = 'PENDING', attempts = 0, next_attempt_at = :now, version = version + 1,
                               updated_at = :now, updated_by = :user
                         where id = :id and status = 'FAILED'
                        """)
                .param("now", now())
                .param("user", user())
                .param("id", jobId)
                .update();
    }

    /** Ghi trạng thái cuối của việc. */
    void finish(UUID jobId, IntegrationJobStatus status, @Nullable String error) {
        jdbc.sql("""
                        update plt.integration_job
                           set status = :status, last_error = :error, version = version + 1, updated_at = :now,
                               updated_by = :user
                         where id = :id
                        """)
                .param("status", status.name())
                .param("error", truncate(error))
                .param("now", now())
                .param("user", user())
                .param("id", jobId)
                .update();
    }

    boolean hasResult(UUID jobId) {
        return jdbc.sql("select exists (select 1 from plt.integration_result where job_id = :id)")
                .param("id", jobId)
                .query(Boolean.class)
                .single();
    }

    /** Kết quả của việc là "từ chối" và đã áp vào chứng từ nguồn. */
    boolean hasAppliedRejection(UUID jobId) {
        return jdbc.sql("""
                        select exists (select 1 from plt.integration_result
                                        where job_id = :id and outcome <> 'SUCCEEDED' and applied_at is not null)
                        """).param("id", jobId).query(Boolean.class).single();
    }

    /** Trong các việc này, việc đã {@code FAILED} vì kết quả "từ chối" đã áp. */
    Set<UUID> rejected(Collection<UUID> jobIds) {
        return new HashSet<>(
                jdbc.sql("""
                        select j.id from plt.integration_job j
                        where j.id in (:ids) and j.status = 'FAILED'
                          and exists (select 1 from plt.integration_result r
                                       where r.job_id = j.id and r.outcome <> 'SUCCEEDED' and r.applied_at is not null)
                        """).param("ids", jobIds).query(UUID.class).list());
    }

    boolean hasUnappliedResult(UUID jobId) {
        return jdbc.sql("""
                        select exists (select 1 from plt.integration_result where job_id = :id and applied_at is null)
                        """).param("id", jobId).query(Boolean.class).single();
    }

    /** Id của các kết quả chưa áp, theo thứ tự nhận. */
    List<UUID> unappliedResults(int limit) {
        return jdbc.sql("""
                        select id from plt.integration_result where applied_at is null
                        order by received_at, id limit :limit
                        """).param("limit", limit).query(UUID.class).list();
    }

    /** Khóa một kết quả chưa áp; rỗng khi đã áp. */
    Optional<StoredResult> lockUnapplied(UUID resultId) {
        return jdbc.sql("""
                        select job_id, outcome, error, data::text as data, document, sha256
                        from plt.integration_result where id = :id and applied_at is null for update
                        """)
                .param("id", resultId)
                .query((rs, row) -> new StoredResult(
                        rs.getObject("job_id", UUID.class),
                        "SUCCEEDED".equals(rs.getString("outcome")),
                        rs.getString("error"),
                        rs.getString("data"),
                        rs.getBytes("document"),
                        rs.getString("sha256")))
                .optional();
    }

    void markApplied(UUID resultId) {
        jdbc.sql("update plt.integration_result set applied_at = :now where id = :id")
                .param("now", now())
                .param("id", resultId)
                .update();
    }

    List<JobCount> counts() {
        return jdbc.sql("""
                        select job_type, status, count(*) as n from plt.integration_job
                        where status <> 'SUCCEEDED' group by job_type, status
                        """)
                .query((rs, row) -> new JobCount(
                        rs.getString("job_type"),
                        IntegrationJobStatus.valueOf(rs.getString("status")),
                        rs.getLong("n")))
                .list();
    }

    private void changeSending(UUID jobId, IntegrationJobStatus status, @Nullable String error, Instant nextAttemptAt) {
        jdbc.sql("""
                        update plt.integration_job
                           set status = :status, last_error = :error, next_attempt_at = :next, version = version + 1,
                               updated_at = :now, updated_by = :user
                         where id = :id and status = 'SENDING'
                        """)
                .param("status", status.name())
                .param("error", truncate(error))
                .param("next", Timestamp.from(nextAttemptAt))
                .param("now", now())
                .param("user", user())
                .param("id", jobId)
                .update();
    }

    private static @Nullable String truncate(@Nullable String error) {
        return error == null || error.length() <= ERROR_MAX_LENGTH ? error : error.substring(0, ERROR_MAX_LENGTH);
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static UUID user() {
        return TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
    }
}
