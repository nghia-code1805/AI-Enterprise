package vn.mep.platform.internal.changefeed;

import java.time.Clock;
import java.util.Set;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunner;

/**
 * Dọn {@code plt.change_feed} quá hạn lưu (ADR 0007, ADR 0017): xóa dòng có {@code changed_at} cũ hơn
 * {@code mep.change-feed.retention} (mặc định 24 giờ) tính từ bean {@code Clock}, của mọi tenant, qua hàm
 * {@code SECURITY DEFINER} {@code plt.purge_change_feed} (ADR 0016), đồng thời đẩy mốc dọn để người đọc có phiên bản cũ hơn
 * mốc biết phải tải lại. Chạy theo {@code mep.jobs.change-feed-purge.cron}, mỗi lần một bản worker nhờ ShedLock, và ghi
 * {@code plt.job_run} qua {@link JobRunner} (số đã xóa là số đã xử lý). Một lần gọi hàm là xong: hàm xóa một lượt theo
 * phiên bản, không theo lô.
 * <p>
 * Lớp không {@code final} và {@link #run()} là phương thức công khai: {@code @SchedulerLock} bọc bean bằng proxy lớp.
 */
@Component
@Profile("worker")
public class ChangeFeedPurgeJob {

    static final String NAME = "change-feed-purge";

    /** Giữ khóa tối thiểu bấy lâu sau khi chạy xong (mặc định 30 giây); test đặt {@code PT0S} để gọi {@code run()} nhiều lần. */
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.change-feed-purge.lock-at-least-for:PT30S}";

    private final JobRunner runner;
    private final ChangeFeedStore store;
    private final Clock clock;
    private final ChangeFeedProperties properties;

    ChangeFeedPurgeJob(JobRunner runner, ChangeFeedStore store, Clock clock, ChangeFeedProperties properties) {
        this.runner = runner;
        this.store = store;
        this.clock = clock;
        this.properties = properties;
    }

    @Scheduled(cron = "${mep.jobs.change-feed-purge.cron}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> store.purge(clock.instant().minus(properties.retention())));
    }
}
