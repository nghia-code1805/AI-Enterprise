package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.job.JobRunPurgeJob;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;

/**
 * {@link JobRunner} trên PostgreSQL thật: mỗi lần chạy job ghi một dòng {@code plt.job_run} (RUNNING rồi SUCCEEDED hay
 * FAILED) bằng transaction riêng, lỗi của job được ghi lại chứ không ném ra scheduler, và job chạy dưới danh tính
 * hệ thống với đúng quyền đã khai báo.
 * <p>
 * Mọi IT dùng chung một database nên mỗi test dùng tên job riêng và chỉ đọc dòng của tên đó.
 */
@MepWorkerIntegrationTest
class JobRunnerIT {

    private static final Instant T0 = Instant.parse("2026-03-01T03:00:00Z");

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    JobRunner runner;

    @Autowired
    JobRunPurgeJob jobRunPurgeJob;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MeterRegistry meters;

    @Autowired
    TransactionTemplate tx;

    /**
     * Chứng minh lịch thật sự tắt: không có bộ xử lý {@code @Scheduled} nào trong context. Khóa {@code
     * mep.worker.scheduling.enabled=false} một mình không đủ vì Spring Modulith Moments tự bật {@code @EnableScheduling};
     * còn lịch thì job và poller outbox của mọi context worker chạy theo giờ thật trên database dùng chung và làm test
     * khác đỏ chập chờn (chạy sự kiện hai lần, dòng {@code job_run} lạ).
     */
    @Test
    void noScheduledTaskProcessorExistsInTheTestContext() {
        assertThat(applicationContext.getBeanNamesForType(ScheduledAnnotationBeanPostProcessor.class))
                .as("context test không được có bộ xử lý @Scheduled")
                .isEmpty();
    }

    @Test
    void successfulRunIsRecorded() {
        String job = uniqueJobName();
        clock.setInstant(T0);

        runner.run(job, Set.of(), () -> {
            clock.advance(Duration.ofSeconds(5));
            return 42L;
        });

        JobRunRow row = onlyRunOf(job);
        assertThat(row.status()).isEqualTo("SUCCEEDED");
        assertThat(row.processedCount()).isEqualTo(42L);
        assertThat(row.startedAt()).isEqualTo(T0);
        assertThat(row.finishedAt()).isEqualTo(T0.plusSeconds(5));
        assertThat(row.errorMessage()).isNull();
        assertThat(row.instanceId()).isNotBlank();
        assertThat(row.traceId()).matches("[0-9a-f]{32}");
    }

    @Test
    void failedRunIsRecordedAndNotRethrown() {
        String job = uniqueJobName();
        clock.setInstant(T0);

        assertThatCode(() -> runner.run(job, Set.of(), () -> {
                    clock.advance(Duration.ofSeconds(2));
                    throw new IllegalStateException("không kết nối được ngân hàng");
                }))
                .doesNotThrowAnyException();

        JobRunRow row = onlyRunOf(job);
        assertThat(row.status()).isEqualTo("FAILED");
        assertThat(row.processedCount()).isNull();
        assertThat(row.startedAt()).isEqualTo(T0);
        assertThat(row.finishedAt()).isEqualTo(T0.plusSeconds(2));
        assertThat(row.errorMessage())
                .startsWith("java.lang.IllegalStateException: ")
                .contains("không kết nối được ngân hàng");
        assertThat(row.traceId()).matches("[0-9a-f]{32}");
    }

    /**
     * Mỗi lần chạy tăng {@code mep.job.runs} đúng nhãn {@code result} và ghi một mẫu vào Timer {@code mep.job.duration};
     * nhãn chỉ có tên job (hữu hạn), không có tenant hay người dùng.
     */
    @Test
    void successfulAndFailedRunsAreCountedPerJobAndResult() {
        String job = uniqueJobName();

        runner.run(job, Set.of(), () -> 1L);
        runner.run(job, Set.of(), () -> {
            throw new IllegalStateException("lỗi giả");
        });
        runner.run(job, Set.of(), () -> 2L);

        assertThat(meters.get("mep.job.runs")
                        .tag("job", job)
                        .tag("result", "success")
                        .counter()
                        .count())
                .isEqualTo(2.0);
        assertThat(meters.get("mep.job.runs")
                        .tag("job", job)
                        .tag("result", "failure")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        var timer = meters.get("mep.job.duration").tag("job", job).timer();
        assertThat(timer.count()).isEqualTo(3L);
        assertThat(meters.get("mep.job.runs").tag("job", job).counters())
                .allSatisfy(counter -> assertThat(counter.getId().getTags())
                        .extracting(tag -> tag.getKey())
                        // application và role: nhãn tĩnh chung (management.metrics.tags, M6); không tenantId, userId,
                        // actor.
                        .containsExactlyInAnyOrder("job", "result", "application", "role"));
    }

    /**
     * {@code increase()} của Prometheus bỏ qua chuỗi mới xuất hiện ở giá trị 1: nếu {@code failure} chỉ xuất hiện lúc job hỏng
     * lần đầu thì lần hỏng đó vô hình. Đăng ký sẵn cho cả hai kết quả ở 0, và lần chạy của job chưa đăng ký cũng tự có đủ.
     */
    @Test
    void registerCreatesBothResultSeriesAtZeroAndRunsMoveOnlyTheirOwn() {
        String job = uniqueJobName();

        runner.register(job);

        assertThat(resultCount(job, "success")).isZero();
        assertThat(resultCount(job, "failure")).isZero();
        assertThat(meters.get("mep.job.duration").tag("job", job).timer().count())
                .isZero();

        runner.run(job, Set.of(), () -> 1L);
        assertThat(resultCount(job, "success")).isEqualTo(1.0);
        assertThat(resultCount(job, "failure")).isZero();

        runner.run(job, Set.of(), () -> {
            throw new IllegalStateException("lỗi giả");
        });
        assertThat(resultCount(job, "success")).isEqualTo(1.0);
        assertThat(resultCount(job, "failure")).isEqualTo(1.0);
    }

    @Test
    void jobThatNeverRegisteredStillGetsBothSeriesOnItsFirstRun() {
        String job = uniqueJobName();

        runner.run(job, Set.of(), () -> 1L);

        assertThat(resultCount(job, "success")).isEqualTo(1.0);
        assertThat(resultCount(job, "failure")).isZero();
    }

    /** Bốn job dọn đăng ký chuỗi ở constructor: có ở 0 từ lúc worker khởi động, trước khi job nào chạy. */
    @Test
    void purgeJobsRegisterTheirSeriesAtStartup() {
        for (String job : List.of("idempotency-purge", "outbox-purge", "change-feed-purge", "job-run-purge")) {
            assertThat(meters.find("mep.job.runs")
                            .tag("job", job)
                            .tag("result", "failure")
                            .counter())
                    .as("chuỗi failure của %s", job)
                    .isNotNull();
            assertThat(meters.find("mep.job.runs")
                            .tag("job", job)
                            .tag("result", "success")
                            .counter())
                    .as("chuỗi success của %s", job)
                    .isNotNull();
            assertThat(meters.find("mep.job.duration").tag("job", job).timer())
                    .as("Timer của %s", job)
                    .isNotNull();
        }
    }

    private double resultCount(String job, String result) {
        return meters.get("mep.job.runs")
                .tag("job", job)
                .tag("result", result)
                .counter()
                .count();
    }

    @Test
    void longErrorMessageIsTruncatedTo2000Characters() {
        String job = uniqueJobName();

        runner.run(job, Set.of(), () -> {
            throw new IllegalStateException("x".repeat(5000));
        });

        assertThat(onlyRunOf(job).errorMessage()).hasSize(2000);
    }

    @Test
    void runIsVisibleAsRunningWhileTheWorkExecutes() {
        String job = uniqueJobName();
        AtomicReference<String> statusSeenByWork = new AtomicReference<>();

        runner.run(job, Set.of(), () -> {
            statusSeenByWork.set(jdbc.sql("select status from plt.job_run where job_name = :job")
                    .param("job", job)
                    .query(String.class)
                    .single());
            return 0L;
        });

        // Dòng RUNNING đã commit bằng transaction riêng trước khi job chạy, nên thấy được từ bên trong job.
        assertThat(statusSeenByWork.get()).isEqualTo("RUNNING");
        assertThat(onlyRunOf(job).status()).isEqualTo("SUCCEEDED");
    }

    @Test
    void workRunsAsSystemActorWithDeclaredPermissions() {
        String job = uniqueJobName();
        List<String> seen = new ArrayList<>();

        runner.run(job, Set.of("tst.job:run"), () -> {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            seen.add(authentication.getName());
            authentication.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .forEach(seen::add);
            return 1L;
        });

        assertThat(seen).containsExactly("system:job:" + job, "tst.job:run");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    /**
     * Job là việc đứng ngoài transaction (một tenant một transaction mở bên trong phần việc): gọi {@code run} giữa một
     * transaction đang chạy là lỗi lập trình, bị từ chối trước khi làm gì, và không để lại dòng {@code job_run} nào.
     */
    @Test
    void runInsideATransactionIsRejected() {
        String job = uniqueJobName();
        AtomicBoolean ran = new AtomicBoolean();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> runner.run(job, Set.of(), () -> {
                    ran.set(true);
                    return 1L;
                })))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transaction đang chạy");

        assertThat(ran).isFalse();
        assertThat(countRunsOf(job)).isZero();
    }

    /** Dòng {@code job_run} ghi bằng transaction riêng nên không bị cuốn theo khi transaction của chính phần việc bị hủy. */
    @Test
    void runIsRecordedIndependentlyOfTheWorksOwnTransaction() {
        String job = uniqueJobName();

        runner.run(job, Set.of(), () -> {
            tx.executeWithoutResult(status -> status.setRollbackOnly());
            return 7L;
        });

        JobRunRow row = onlyRunOf(job);
        assertThat(row.status()).isEqualTo("SUCCEEDED");
        assertThat(row.processedCount()).isEqualTo(7L);
    }

    /**
     * {@code plt.job_run} là bảng chung không có RLS, còn thông điệp lỗi của PostgreSQL chứa giá trị của dòng vi phạm
     * ({@code Failing row contains (...)}), vốn thuộc về một tenant. Ở đây ép một lỗi ràng buộc thật (cột {@code job_name}
     * không được null) với một giá trị nhận dạng được, rồi đòi lỗi ghi vào bảng chỉ có tên lớp và SQLState.
     */
    @Test
    void sqlErrorTextIsNotStoredInJobRun() {
        String job = uniqueJobName();

        runner.run(job, Set.of(), () -> {
            tx.executeWithoutResult(
                    status -> jdbc.sql("""
                            insert into plt.job_run (id, job_name, instance_id, started_at, status)
                            values (:id, null, 'giá-trị-nhạy-cảm-của-tenant', now(), 'RUNNING')
                            """).param("id", UUID.randomUUID()).update());
            return 0L;
        });

        JobRunRow row = onlyRunOf(job);
        assertThat(row.status()).isEqualTo("FAILED");
        assertThat(row.errorMessage())
                .endsWith(" (SQLState 23502)")
                .doesNotContain("giá-trị-nhạy-cảm-của-tenant")
                .doesNotContain("Failing row")
                .doesNotContain("violates");
    }

    /**
     * Job dọn lịch sử chỉ xóa dòng cũ hơn {@code mep.jobs.job-run-purge.retention} (90 ngày) so với bean {@code Clock}.
     * Test đặt {@code lock-at-least-for} của job về {@code PT0S} ({@code MepWorkerIntegrationTest}) nên ShedLock không
     * giữ khóa sau khi xong và có thể gọi {@code run()} bao nhiêu lần cũng được.
     */
    @Test
    void jobRunPurgeDeletesOnlyRowsOlderThanRetention() {
        // Đồng hồ ở mốc mặc định của test (15/01/2026): mốc cắt là 17/10/2025, nên chỉ dòng mẫu cũ bị xóa, không đụng
        // dòng
        // của test khác dùng chung database (đều từ năm 2026).
        String oldJob = uniqueJobName();
        String recentJob = uniqueJobName();
        insertRun(oldJob, Instant.parse("2025-01-01T00:00:00Z"));
        insertRun(recentJob, Instant.parse("2026-01-01T00:00:00Z"));

        jobRunPurgeJob.run();

        assertThat(countRunsOf(oldJob)).isZero();
        assertThat(countRunsOf(recentJob)).isEqualTo(1);
        JobRunRow purgeRun = latestRunOf("job-run-purge");
        assertThat(purgeRun.status()).isEqualTo("SUCCEEDED");
        assertThat(purgeRun.processedCount()).isGreaterThanOrEqualTo(1L);
    }

    private void insertRun(String job, Instant startedAt) {
        jdbc.sql("""
                        insert into plt.job_run (id, job_name, instance_id, started_at, finished_at, status, processed_count)
                        values (:id, :job, 'it', cast(:at as timestamptz), cast(:at as timestamptz), 'SUCCEEDED', 0)
                        """)
                .param("id", UUID.randomUUID())
                .param("job", job)
                .param("at", OffsetDateTime.ofInstant(startedAt, java.time.ZoneOffset.UTC))
                .update();
    }

    private long countRunsOf(String job) {
        Long count = jdbc.sql("select count(*) from plt.job_run where job_name = :job")
                .param("job", job)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    private JobRunRow onlyRunOf(String job) {
        List<JobRunRow> rows = runsOf(job);
        assertThat(rows).as("số dòng job_run của %s", job).hasSize(1);
        return rows.get(0);
    }

    private JobRunRow latestRunOf(String job) {
        List<JobRunRow> rows = runsOf(job);
        assertThat(rows).as("job_run của %s", job).isNotEmpty();
        return rows.get(rows.size() - 1);
    }

    private List<JobRunRow> runsOf(String job) {
        return jdbc.sql("""
                        select status, processed_count, started_at, finished_at, error_message, instance_id, trace_id
                        from plt.job_run where job_name = :job order by started_at, id
                        """)
                .param("job", job)
                .query((rs, rowNum) -> {
                    OffsetDateTime started = rs.getObject("started_at", OffsetDateTime.class);
                    OffsetDateTime finished = rs.getObject("finished_at", OffsetDateTime.class);
                    Long processed = rs.getObject("processed_count", Long.class);
                    return new JobRunRow(
                            rs.getString("status"),
                            processed,
                            started == null ? null : started.toInstant(),
                            finished == null ? null : finished.toInstant(),
                            rs.getString("error_message"),
                            rs.getString("instance_id"),
                            rs.getString("trace_id"));
                })
                .list();
    }

    private static String uniqueJobName() {
        return "it-" + UUID.randomUUID();
    }

    /** Một dòng {@code plt.job_run} đọc lại cho test. */
    private record JobRunRow(
            String status,
            Long processedCount,
            Instant startedAt,
            Instant finishedAt,
            String errorMessage,
            String instanceId,
            String traceId) {}
}
