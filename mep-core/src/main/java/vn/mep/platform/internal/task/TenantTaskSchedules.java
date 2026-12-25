package vn.mep.platform.internal.task;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.kernel.ScheduledTenantTask;

/**
 * Đặt lịch cho mọi {@link ScheduledTenantTask} (ADR 0064). Cấu hình ở {@code mep.jobs.<tên>}: {@code cron} bắt buộc, {@code
 * lock-at-least-for} mặc định 30 giây, {@code lock-at-most-for} mặc định 1 giờ (một lần chạy đi qua mọi doanh nghiệp nên lâu hơn job
 * thường); múi giờ là {@code mep.jobs.zone}. Sai cấu hình thì dựng context hỏng, kể cả khi lịch đang tắt.
 */
@Component
@Profile("worker")
class TenantTaskSchedules implements SchedulingConfigurer, SmartInitializingSingleton {

    private static final Pattern NAME = Pattern.compile("[a-z]+(-[a-z]+)*");

    /** Lịch của một việc. */
    private record Schedule(ScheduledTenantTask task, CronTrigger trigger, Duration atMost, Duration atLeast) {}

    private final List<Schedule> schedules = new ArrayList<>();
    private final TenantTaskRunner tasks;
    private final JobRunner jobs;
    private final LockingTaskExecutor locks;
    private final Clock clock;

    TenantTaskSchedules(
            List<ScheduledTenantTask> declared,
            TenantTaskRunner tasks,
            JobRunner jobs,
            LockProvider lockProvider,
            Environment environment,
            Clock clock) {
        this.tasks = tasks;
        this.jobs = jobs;
        this.locks = new DefaultLockingTaskExecutor(lockProvider);
        this.clock = clock;
        ZoneId zone = ZoneId.of(environment.getProperty("mep.jobs.zone", "Asia/Ho_Chi_Minh"));
        for (ScheduledTenantTask task : declared) {
            String name = task.name();
            if (!NAME.matcher(name).matches()) {
                throw new IllegalStateException("Tên việc theo lịch chỉ gồm chữ thường và gạch nối: " + name);
            }
            String prefix = "mep.jobs." + name + ".";
            String cron = environment.getProperty(prefix + "cron");
            if (cron == null || cron.isBlank()) {
                throw new IllegalStateException("Việc theo lịch " + name + " thiếu cấu hình " + prefix + "cron");
            }
            schedules.add(new Schedule(
                    task,
                    new CronTrigger(cron, zone),
                    environment.getProperty(prefix + "lock-at-most-for", Duration.class, Duration.ofHours(1)),
                    environment.getProperty(prefix + "lock-at-least-for", Duration.class, Duration.ofSeconds(30))));
        }
    }

    /** Sau khi mọi job của {@code platform} đã đăng ký tên: hai việc trùng tên thì trùng khóa, một trong hai âm thầm không chạy. */
    @Override
    public void afterSingletonsInstantiated() {
        for (Schedule schedule : schedules) {
            String name = schedule.task().name();
            if (jobs.isRegistered(name)) {
                throw new IllegalStateException("Đã có job hoặc việc theo lịch khác tên " + name);
            }
            jobs.register(name);
        }
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        for (Schedule schedule : schedules) {
            registrar.addCronTask(new CronTask(() -> runLocked(schedule), schedule.trigger()));
        }
    }

    private void runLocked(Schedule schedule) {
        locks.executeWithLock(
                (Runnable) () -> tasks.run(schedule.task()),
                new LockConfiguration(clock.instant(), schedule.task().name(), schedule.atMost(), schedule.atLeast()));
    }
}
