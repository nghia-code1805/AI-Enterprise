package vn.mep.platform.internal.outbox;

import java.time.Clock;
import java.util.Set;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunner;

/**
 * Dọn sự kiện outbox đã {@code DONE} quá hạn lưu (ADR 0017): xóa sự kiện có {@code processed_at} cũ hơn
 * {@code mep.outbox.retention} (mặc định 7 ngày) tính từ bean {@code Clock}, của mọi tenant, qua hàm
 * {@code SECURITY DEFINER} {@code plt.purge_outbox_events} (ADR 0016); dòng {@code plt.outbox_handled} xóa theo. Không bao
 * giờ xóa {@code PENDING}/{@code FAILED}. Chạy theo {@code mep.jobs.outbox-purge.cron}, mỗi lần một bản worker nhờ ShedLock,
 * và ghi {@code plt.job_run} qua {@link JobRunner} (số đã xóa là số đã xử lý). Từng lô {@code mep.outbox.purge-batch-size}
 * sự kiện tới khi lô trả về ít hơn cỡ lô, tối đa {@value #MAX_BATCHES} lô một lần chạy; phần còn lại để lần sau.
 * <p>
 * Lớp không {@code final} và {@link #run()} là phương thức công khai: {@code @SchedulerLock} bọc bean bằng proxy lớp.
 */
@Component
@Profile("worker")
public class OutboxPurgeJob {

    static final String NAME = "outbox-purge";

    /** Giữ khóa tối thiểu bấy lâu sau khi chạy xong (mặc định 30 giây); test đặt {@code PT0S} để gọi {@code run()} nhiều lần. */
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.outbox-purge.lock-at-least-for:PT30S}";

    private static final int MAX_BATCHES = 100;

    private final JobRunner runner;
    private final OutboxStore store;
    private final Clock clock;
    private final OutboxProperties properties;

    OutboxPurgeJob(JobRunner runner, OutboxStore store, Clock clock, OutboxProperties properties) {
        this.runner = runner;
        runner.register(NAME);
        this.store = store;
        this.clock = clock;
        this.properties = properties;
    }

    @Scheduled(cron = "${mep.jobs.outbox-purge.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            long total = 0;
            for (int batch = 0; batch < MAX_BATCHES; batch++) {
                int deleted =
                        store.purgeDone(clock.instant().minus(properties.retention()), properties.purgeBatchSize());
                total += deleted;
                if (deleted < properties.purgeBatchSize()) {
                    break;
                }
            }
            return total;
        });
    }
}
