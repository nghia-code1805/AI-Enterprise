package vn.mep.platform.internal.changefeed;

import java.time.Clock;
import java.util.Set;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunner;

/**
 * Dọn {@code plt.change_feed} quá hạn lưu (ADR 0007, ADR 0017): gọi hàm {@code SECURITY DEFINER} {@code plt.purge_change_feed}
 * (ADR 0016) với {@code now - mep.change-feed.retention} (mặc định 24 giờ, tính từ bean {@code Clock}). Hàm xóa <b>mọi dòng của mọi
 * tenant có {@code changed_at} nhỏ hơn mốc đó</b> và, trong cùng câu lệnh, nâng mốc dọn <b>của từng tenant có dòng bị xóa</b>
 * ({@code plt.change_feed_horizon}) lên {@code seq} lớn nhất đã xóa của tenant đó; tenant không có dòng bị xóa thì mốc đứng
 * yên nên người dùng của họ không bị tải lại oan. Chạy theo {@code mep.jobs.change-feed-purge.cron}, mỗi lần một bản worker
 * nhờ ShedLock, và ghi {@code plt.job_run} qua {@link JobRunner} (số dòng đã xóa là số đã xử lý). Một lần gọi hàm là xong,
 * không chia lô (chi phí cần đo ở M8, xem ADR 0017).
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
        runner.register(NAME);
        this.store = store;
        this.clock = clock;
        this.properties = properties;
    }

    @Scheduled(cron = "${mep.jobs.change-feed-purge.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> store.purge(clock.instant().minus(properties.retention())));
    }
}
