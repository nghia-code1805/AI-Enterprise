package vn.mep.platform.internal.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTask;

/**
 * Poller outbox đăng ký đúng một lịch {@code fixedDelay} lấy từ {@code mep.outbox.poll-interval} ở dạng {@code 3s} của
 * {@code application.yml}. Các IT của worker tắt lịch tự chạy ({@code mep.worker.scheduling.enabled=false}) nên không
 * có gì khác bắt được chuỗi {@code fixedDelayString} sai dạng: ở đây bật {@code @EnableScheduling} thật trên một context nhỏ.
 */
class OutboxPollerSchedulingTest {

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingOn {}

    @Test
    void pollerRunsWithTheConfiguredFixedDelay() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles("worker");
            context.getEnvironment()
                    .getPropertySources()
                    .addFirst(new MapPropertySource("test", Map.of("mep.outbox.poll-interval", "3s")));
            context.registerBean(OutboxProcessor.class, () -> mock(OutboxProcessor.class));
            context.registerBean(OutboxMetrics.class, () -> mock(OutboxMetrics.class));
            context.register(SchedulingOn.class, OutboxPoller.class);
            context.refresh();

            ScheduledAnnotationBeanPostProcessor scheduling =
                    context.getBean(ScheduledAnnotationBeanPostProcessor.class);
            assertThat(scheduling.getScheduledTasks())
                    .extracting(ScheduledTask::getTask)
                    .filteredOn(FixedDelayTask.class::isInstance)
                    .map(FixedDelayTask.class::cast)
                    .singleElement()
                    .extracting(FixedDelayTask::getIntervalDuration)
                    .isEqualTo(Duration.ofSeconds(3));
        }
    }
}
