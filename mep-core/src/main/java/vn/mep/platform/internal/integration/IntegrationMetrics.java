package vn.mep.platform.internal.integration;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.integration.IntegrationJobStore.JobCount;

/**
 * Số việc tích hợp chưa xong theo loại và trạng thái, cộng mọi tenant đang hoạt động: {@code mep.integration.jobs{type,status}}
 * ({@code status} là {@code pending}, {@code sending}, {@code sent}, {@code failed}; không nhãn tenant). Làm mới ở mỗi lần chạy của
 * job gửi việc, scrape không chạy truy vấn. Mọi chuỗi có từ lúc khởi động (giá trị 0). Mỗi bản worker báo số toàn cục của lần nó
 * chạy gần nhất, nên tổng hợp bằng {@code max}.
 */
@Component
@Profile("worker")
class IntegrationMetrics {

    static final String METRIC_JOBS = "mep.integration.jobs";

    private static final List<IntegrationJobStatus> STATUSES = List.of(
            IntegrationJobStatus.PENDING,
            IntegrationJobStatus.SENDING,
            IntegrationJobStatus.SENT,
            IntegrationJobStatus.FAILED);

    private final Map<String, AtomicLong> gauges = new ConcurrentHashMap<>();

    IntegrationMetrics(MeterRegistry registry, IntegrationHandlerRegistry handlers) {
        for (String type : handlers.jobTypes()) {
            for (IntegrationJobStatus status : STATUSES) {
                AtomicLong value = new AtomicLong();
                gauges.put(key(type, status), value);
                Gauge.builder(METRIC_JOBS, value, AtomicLong::get)
                        .description("Việc tích hợp với hệ thống ngoài chưa xong, theo loại và trạng thái")
                        .tag("type", type)
                        .tag("status", status.name().toLowerCase(Locale.ROOT))
                        .register(registry);
            }
        }
    }

    /** Thay toàn bộ số liệu bằng tổng của một lần quét mọi tenant. */
    void update(List<JobCount> counts) {
        Map<String, Long> totals = new ConcurrentHashMap<>();
        for (JobCount count : counts) {
            totals.merge(key(count.jobType(), count.status()), count.count(), Long::sum);
        }
        gauges.forEach((key, gauge) -> gauge.set(totals.getOrDefault(key, 0L)));
    }

    private static String key(String type, IntegrationJobStatus status) {
        return type + "/" + status;
    }
}
