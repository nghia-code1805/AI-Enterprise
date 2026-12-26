package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.changefeed.ChangeFeedPurgeJob;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.outbox.OutboxPoller;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.internal.outbox.OutboxPurgeJob;
import vn.mep.platform.internal.web.idempotency.IdempotencyPurgeJob;
import vn.mep.testsupport.MepIntegrationTest;

/**
 * Tiến trình chạy <b>chỉ</b> profile {@code worker} (đúng như core-worker thật): không có controller, có khung job và
 * job dọn idempotency, actuator mở health nhưng đóng phần còn lại, và job chạy được trên database thật rồi ghi
 * {@code plt.job_run}. Profile {@code worker} tắt Flyway nên test bật lại để chạy một mình trên database còn trống;
 * lịch tự chạy tắt để không job nào chạy giữa các test; {@code lock-at-least-for} của bốn job đặt {@code PT0S} (cùng
 * giá trị với {@code MepWorkerIntegrationTest}) để gọi {@code run()} nhiều lần trong một lượt test.
 * <p>
 * Mọi IT dùng chung một database và job {@code idempotency-purge} có thể có dòng {@code job_run} từ lượt chạy khác của
 * cùng lớp test, nên mỗi test chỉ khẳng định về dòng mà chính lần {@code run()} của nó vừa tạo.
 */
@MepIntegrationTest
@ActiveProfiles("worker")
@TestPropertySource(
        properties = {
            "mep.worker.scheduling.enabled=false",
            // Moments tự bật @EnableScheduling: phải tắt cùng khóa trên (xem MepWorkerIntegrationTest).
            "spring.modulith.moments.enabled=false",
            "spring.flyway.enabled=true",
            "mep.jobs.idempotency-purge.lock-at-least-for=PT0S",
            "mep.jobs.job-run-purge.lock-at-least-for=PT0S",
            "mep.jobs.tenant-provisioning.lock-at-least-for=PT0S",
            "mep.jobs.account-provisioning.lock-at-least-for=PT0S",
            "mep.jobs.integration-dispatch.lock-at-least-for=PT0S",
            "mep.jobs.integration-results.lock-at-least-for=PT0S",
            "mep.jobs.outbox-purge.lock-at-least-for=PT0S",
            "mep.jobs.change-feed-purge.lock-at-least-for=PT0S"
        })
@AutoConfigureMockMvc
class WorkerProfileIT {

    private static final String JOB = "idempotency-purge";

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    ApplicationContext context;

    @Autowired
    MockMvc mvc;

    @Autowired
    IdempotencyPurgeJob idempotencyPurgeJob;

    @Autowired
    ChangeFeedPurgeJob changeFeedPurgeJob;

    @Autowired
    JdbcClient jdbc;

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
    void workerProfileHasNoRestController() {
        assertThat(context.getBeansWithAnnotation(RestController.class)).isEmpty();
    }

    @Test
    void workerProfileHasTheJobFramework() {
        assertThat(context.getBeansOfType(JobRunner.class)).hasSize(1);
        assertThat(context.getBeansOfType(WorkerScope.class)).hasSize(1);
        assertThat(context.getBeansOfType(IdempotencyPurgeJob.class)).hasSize(1);
    }

    /**
     * Worker có bộ xử lý outbox đầy đủ (bộ xử lý, poller, job dọn). Handler nạp ở profile này chỉ có handler hạch toán
     * của {@code accounting} (không gắn profile, ADR 0033), handler chạy MRP và xếp lịch xưởng của {@code manufacturing} (ADR 0053,
     * 0065) và handler tính lương của {@code hr} (ADR 0058); handler mẫu chỉ nạp ở {@code MepWorkerIntegrationTest}.
     */
    @Test
    void workerProfileHasTheOutboxWorkerEvenWithoutHandlers() {
        assertThat(context.getBeansOfType(OutboxProcessor.class)).hasSize(1);
        assertThat(context.getBeansOfType(OutboxPoller.class)).hasSize(1);
        assertThat(context.getBeansOfType(OutboxPurgeJob.class)).hasSize(1);
        assertThat(context.getBeansOfType(OutboxHandler.class).values())
                .extracting(handler -> handler.getClass().getName())
                .filteredOn(name -> !name.startsWith("vn.mep.accounting.internal.posting."))
                .containsExactlyInAnyOrder(
                        "vn.mep.hr.internal.payroll.PayrollCalculationHandler",
                        "vn.mep.manufacturing.internal.mrp.MrpRequestedHandler",
                        "vn.mep.manufacturing.internal.schedule.ScheduleRequestedHandler");
    }

    /**
     * Worker có job dọn change feed (ADR 0017) và chạy được trên database thật dưới khóa ShedLock: mỗi lần {@code run()} ghi một
     * dòng {@code plt.job_run} {@code SUCCEEDED}, gọi hai lần liền đều chạy vì {@code lock-at-least-for=PT0S}. Chỉ khẳng định về dòng
     * {@code job_run} của chính lần chạy này (database dùng chung, số dòng đã dọn tùy dữ liệu của test khác).
     */
    @Test
    void changeFeedPurgeJobRunsAndIsRecorded() {
        assertThat(context.getBeansOfType(ChangeFeedPurgeJob.class)).hasSize(1);
        String name = "change-feed-purge";
        Set<UUID> before = new HashSet<>(jdbc.sql("select id from plt.job_run where job_name = :job")
                .param("job", name)
                .query(UUID.class)
                .list());

        changeFeedPurgeJob.run();
        changeFeedPurgeJob.run();

        List<String> statuses = jdbc
                .sql("select id, status from plt.job_run where job_name = :job")
                .param("job", name)
                .query((rs, rowNum) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("status")))
                .list()
                .stream()
                .filter(run -> !before.contains(run.getKey()))
                .map(Map.Entry::getValue)
                .toList();
        assertThat(statuses).containsExactly("SUCCEEDED", "SUCCEEDED");
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void prometheusNeedsAToken() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
    }

    /**
     * Job chạy trên database thật dưới khóa ShedLock, mỗi lần {@code run()} ghi một dòng {@code plt.job_run}
     * {@code SUCCEEDED}, và khóa của job có ở {@code plt.shedlock}. Gọi hai lần liền đều chạy vì khóa được nhả ngay
     * ({@code lock-at-least-for=PT0S}): chứng minh {@code ${mep.jobs.idempotency-purge.lock-at-least-for}} trong
     * {@code @SchedulerLock} được ShedLock giải placeholder (nếu không, chuỗi {@code ${...}} thô không phải thời lượng
     * ISO-8601 và lần gọi đã lỗi, còn mặc định {@code PT30S} thì lần thứ hai bị bỏ qua).
     */
    @Test
    void idempotencyPurgeJobRunsUnderShedLockAndIsRecordedEachTime() {
        Set<UUID> before = runIdsOf(JOB);

        idempotencyPurgeJob.run();
        idempotencyPurgeJob.run();

        List<RunRow> created = newRunsSince(before);
        assertThat(created).hasSize(2).allSatisfy(run -> {
            assertThat(run.status()).isEqualTo("SUCCEEDED");
            assertThat(run.processedCount()).isNotNull();
        });
        assertThat(jdbc.sql("select count(*) from plt.shedlock where name = :name")
                        .param("name", JOB)
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
    }

    /**
     * Khóa là khóa thật: khi một bản worker khác đang giữ khóa ({@code lock_until} còn ở tương lai) thì lần gọi này bị bỏ
     * qua, không chạy việc và không để lại dòng {@code job_run}.
     */
    @Test
    void idempotencyPurgeJobIsSkippedWhileAnotherWorkerHoldsTheLock() {
        jdbc.sql("""
                        insert into plt.shedlock (name, lock_until, locked_at, locked_by)
                        values (:name, timezone('utc', now()) + interval '10 minutes', timezone('utc', now()), 'worker-khac')
                        on conflict (name) do update
                            set lock_until = excluded.lock_until, locked_at = excluded.locked_at, locked_by = excluded.locked_by
                        """).param("name", JOB).update();
        try {
            Set<UUID> before = runIdsOf(JOB);

            idempotencyPurgeJob.run();

            assertThat(newRunsSince(before)).isEmpty();
        } finally {
            jdbc.sql("delete from plt.shedlock where name = :name")
                    .param("name", JOB)
                    .update();
        }
    }

    /**
     * ShedLock ghi giờ UTC dạng {@code timestamp} (không múi giờ) vào {@code plt.shedlock}; cột cũng là {@code timestamp}
     * nên mọi phép so sánh là {@code timestamp} với {@code timestamp}, không đổi theo múi giờ của phiên (máy worker nào,
     * JVM múi giờ nào cũng như nhau). Cột {@code timestamptz} thì giá trị ghi bị hiểu theo múi giờ phiên lúc ghi và so
     * theo múi giờ phiên lúc đọc: lệch hàng giờ khi hai phiên khác múi giờ. Đọc lại bằng ba múi giờ phiên khác nhau
     * (ít nhất hai khác múi giờ mặc định của JVM) và đòi chênh lệch với {@code timezone('utc', now())} chỉ vài giây.
     */
    @Test
    void shedLockTimesAreUtcWhateverTheSessionTimeZone() {
        idempotencyPurgeJob.run();

        for (String zone : List.of("UTC", "Asia/Ho_Chi_Minh", "America/Los_Angeles")) {
            Double lockAgeSeconds = tx.execute(status -> {
                jdbc.sql("select set_config('TimeZone', :zone, true)")
                        .param("zone", zone)
                        .query(String.class)
                        .single();
                return jdbc.sql("""
                                select extract(epoch from (timezone('utc', now()) - locked_at))::float8
                                from plt.shedlock where name = :name
                                """).param("name", JOB).query(Double.class).single();
            });
            assertThat(lockAgeSeconds)
                    .as("tuổi của khóa khi phiên đọc ở %s", zone)
                    .isBetween(-5.0, 120.0);
        }
    }

    private Set<UUID> runIdsOf(String job) {
        return new HashSet<>(jdbc.sql("select id from plt.job_run where job_name = :job")
                .param("job", job)
                .query(UUID.class)
                .list());
    }

    /** Các dòng {@code job_run} của job mà trước đó chưa có (tức do lần gọi vừa rồi tạo ra). */
    private List<RunRow> newRunsSince(Set<UUID> before) {
        return jdbc
                .sql("select id, status, processed_count from plt.job_run where job_name = :job order by id")
                .param("job", JOB)
                .query((rs, rowNum) -> new RunRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("status"),
                        rs.getObject("processed_count", Long.class)))
                .list()
                .stream()
                .filter(run -> !before.contains(run.id()))
                .toList();
    }

    private record RunRow(UUID id, String status, Long processedCount) {}
}
