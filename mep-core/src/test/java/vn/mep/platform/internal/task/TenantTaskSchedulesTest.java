package vn.mep.platform.internal.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.kernel.ScheduledTenantTask;

/** Cấu hình sai của việc theo lịch phải làm worker không khởi động (ADR 0064), thay vì âm thầm không chạy. */
class TenantTaskSchedulesTest {

    private final MockEnvironment environment = new MockEnvironment();
    private final Set<String> registered = new HashSet<>();

    @Test
    void everyDeclaredTaskGetsItsCron() {
        environment.setProperty("mep.jobs.viec-mot.cron", "0 15 0 * * *");
        environment.setProperty("mep.jobs.viec-hai.cron", "0 30 3 * * *");
        TenantTaskSchedules schedules = schedules("viec-mot", "viec-hai");
        schedules.afterSingletonsInstantiated();
        ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();
        schedules.configureTasks(registrar);
        assertThat(registrar.getCronTaskList()).hasSize(2);
        assertThat(registrar.getCronTaskList().getFirst().getExpression()).isEqualTo("0 15 0 * * *");
    }

    @Test
    void aTaskWithoutCronStopsTheStartup() {
        assertThatThrownBy(() -> schedules("viec-mot"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mep.jobs.viec-mot.cron");
        environment.setProperty("mep.jobs.viec-mot.cron", " ");
        assertThatThrownBy(() -> schedules("viec-mot")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void twoTasksOrATaskAndAPlatformJobCannotShareAName() {
        environment.setProperty("mep.jobs.viec-mot.cron", "0 15 0 * * *");
        assertThatThrownBy(() -> schedules("viec-mot", "viec-mot").afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("viec-mot");
        environment.setProperty("mep.jobs.outbox-purge.cron", "0 15 0 * * *");
        registered.add("outbox-purge");
        assertThatThrownBy(() -> schedules("outbox-purge").afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outbox-purge");
    }

    @Test
    void aNameIsLowercaseWithHyphens() {
        environment.setProperty("mep.jobs.ViecMot.cron", "0 15 0 * * *");
        assertThatThrownBy(() -> schedules("ViecMot")).isInstanceOf(IllegalStateException.class);
    }

    private TenantTaskSchedules schedules(String... names) {
        JobRunner jobs = mock(JobRunner.class);
        when(jobs.isRegistered(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> registered.contains(call.<String>getArgument(0)));
        org.mockito.Mockito.doAnswer(call -> registered.add(call.getArgument(0)))
                .when(jobs)
                .register(org.mockito.ArgumentMatchers.anyString());
        return new TenantTaskSchedules(
                List.of(names).stream().map(TenantTaskSchedulesTest::task).toList(),
                mock(TenantTaskRunner.class),
                jobs,
                mock(LockProvider.class),
                environment,
                Clock.systemUTC());
    }

    private static ScheduledTenantTask task(String name) {
        return new ScheduledTenantTask() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Set<String> permissions() {
                return Set.of();
            }

            @Override
            public int runBatch() {
                return 0;
            }
        };
    }
}
