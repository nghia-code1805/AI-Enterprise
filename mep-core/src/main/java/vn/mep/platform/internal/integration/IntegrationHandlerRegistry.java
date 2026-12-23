package vn.mep.platform.internal.integration;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.IntegrationResultHandler;

/** Các {@link IntegrationResultHandler} theo loại việc, dựng một lần lúc khởi động; hai bean cùng loại thì lõi không khởi động. */
@Component
class IntegrationHandlerRegistry {

    private final Map<String, IntegrationResultHandler<?>> byType = new TreeMap<>();

    IntegrationHandlerRegistry(List<IntegrationResultHandler<?>> handlers) {
        for (IntegrationResultHandler<?> handler : handlers) {
            IntegrationResultHandler<?> previous = byType.put(handler.jobType(), handler);
            if (previous != null) {
                throw new IllegalStateException(
                        "Hai IntegrationResultHandler cùng loại việc " + handler.jobType() + ": "
                                + previous.getClass().getName() + " và "
                                + handler.getClass().getName());
            }
        }
    }

    /** Loại việc đã đăng ký, sắp theo tên. */
    List<String> jobTypes() {
        return List.copyOf(byType.keySet());
    }

    IntegrationResultHandler<?> require(String jobType) {
        IntegrationResultHandler<?> handler = byType.get(jobType);
        if (handler == null) {
            throw new IllegalStateException("Không có IntegrationResultHandler cho loại việc " + jobType);
        }
        return handler;
    }
}
