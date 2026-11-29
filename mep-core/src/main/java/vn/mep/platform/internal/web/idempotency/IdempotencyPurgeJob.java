package vn.mep.platform.internal.web.idempotency;

import java.time.Clock;
import java.util.Set;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunner;

/**
 * Dọn bản ghi quá hạn của {@code plt.idempotency_record} (ADR 0014, ADR 0016, ADR 0017): gọi
 * {@link IdempotencyStore#purgeExpired} từng lô {@code mep.jobs.idempotency-purge.batch-size} bản ghi cho tới khi lô trả
 * về ít hơn cỡ lô (hết bản ghi quá hạn), tối đa {@value #MAX_BATCHES} lô một lần chạy; phần còn lại để lần sau. Mốc quá hạn
 * lấy từ bean {@code Clock} ở mỗi lô. Chạy theo {@code mep.jobs.idempotency-purge.cron}, mỗi lần một bản worker nhờ
 * ShedLock, và ghi {@code plt.job_run} qua {@link JobRunner} (số đã xóa là số đã xử lý).
 * <p>
 * Không cần tenant: việc xóa chéo tenant do hàm {@code SECURITY DEFINER} của {@code mep_cross_tenant} làm. Lô lỗi
 * (như {@code lock_timeout} khi một dòng đang bị giữ) làm cả lần chạy {@code FAILED}; lần theo lịch sau thử lại.
 * <p>
 * Lớp không {@code final} và {@link #run()} là phương thức công khai: {@code @SchedulerLock} bọc bean bằng proxy lớp.
 */
@Component
@Profile("worker")
public class IdempotencyPurgeJob {

    static final String NAME = "idempotency-purge";

    /** Giữ khóa tối thiểu bấy lâu sau khi chạy xong (mặc định 30 giây); test đặt {@code PT0S} để gọi {@code run()} nhiều lần. */
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.idempotency-purge.lock-at-least-for:PT30S}";

    private static final int MAX_BATCHES = 100;

    private final JobRunner runner;
    private final IdempotencyStore store;
    private final Clock clock;
    private final int batchSize;

    public IdempotencyPurgeJob(
            JobRunner runner,
            IdempotencyStore store,
            Clock clock,
            @Value("${mep.jobs.idempotency-purge.batch-size}") int batchSize) {
        this.runner = runner;
        runner.register(NAME);
        this.store = store;
        this.clock = clock;
        this.batchSize = batchSize;
    }

    @Scheduled(cron = "${mep.jobs.idempotency-purge.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            long total = 0;
            for (int batch = 0; batch < MAX_BATCHES; batch++) {
                int purged = store.purgeExpired(clock.instant(), batchSize);
                total += purged;
                if (purged < batchSize) {
                    break;
                }
            }
            return total;
        });
    }
}
