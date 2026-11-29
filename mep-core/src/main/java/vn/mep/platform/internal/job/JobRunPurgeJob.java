package vn.mep.platform.internal.job;

import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Dọn lịch sử chạy job: xóa dòng {@code plt.job_run} có {@code started_at} cũ hơn
 * {@code mep.jobs.job-run-purge.retention} (mặc định 90 ngày) tính từ bean {@code Clock}. Chạy theo
 * {@code mep.jobs.job-run-purge.cron}, mỗi lần một bản worker nhờ ShedLock (ADR 0017). Xóa từng lô tối đa
 * {@value #BATCH_SIZE} dòng, tối đa {@value #MAX_BATCHES} lô một lần chạy; phần còn lại để lần sau.
 * <p>
 * Lớp không {@code final} và {@link #run()} là phương thức công khai: {@code @SchedulerLock} bọc bean bằng proxy lớp.
 */
@Component
@Profile("worker")
public class JobRunPurgeJob {

    static final String NAME = "job-run-purge";

    /** Giữ khóa tối thiểu bấy lâu sau khi chạy xong (mặc định 30 giây); test đặt {@code PT0S} để gọi {@code run()} nhiều lần. */
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.job-run-purge.lock-at-least-for:PT30S}";

    private static final int BATCH_SIZE = 10_000;
    private static final int MAX_BATCHES = 100;

    private final JobRunner runner;
    private final JobRunStore store;
    private final Clock clock;
    private final Duration retention;

    public JobRunPurgeJob(
            JobRunner runner,
            JobRunStore store,
            Clock clock,
            @Value("${mep.jobs.job-run-purge.retention}") Duration retention) {
        this.runner = runner;
        runner.register(NAME);
        this.store = store;
        this.clock = clock;
        this.retention = retention;
    }

    @Scheduled(cron = "${mep.jobs.job-run-purge.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            long total = 0;
            for (int batch = 0; batch < MAX_BATCHES; batch++) {
                int deleted = store.deleteStartedBefore(clock.instant().minus(retention), BATCH_SIZE);
                total += deleted;
                if (deleted < BATCH_SIZE) {
                    break;
                }
            }
            return total;
        });
    }
}
