package vn.mep.platform.internal.job;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Bật {@code @Scheduled} cho tiến trình worker (ADR 0017). Tiến trình api không có cấu hình này nên job không bao giờ
 * tự chạy ở đó. Khóa {@code mep.worker.scheduling.enabled} mặc định {@code true}; test đặt {@code false} để job không
 * tự chạy giữa các test (test gọi thẳng {@code run()} của job).
 * <p>
 * Số luồng của scheduler đặt ở {@code spring.task.scheduling.pool.*} ({@code application-worker.yml}): một job chạy lâu
 * không được chặn poller outbox.
 */
@Configuration(proxyBeanMethods = false)
@Profile("worker")
@EnableScheduling
@ConditionalOnProperty(name = "mep.worker.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfiguration {}
