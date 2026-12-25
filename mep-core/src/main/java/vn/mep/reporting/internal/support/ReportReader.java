package vn.mep.reporting.internal.support;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ReportingQueries;
import vn.mep.platform.kernel.ReportingQueries.Snapshot;
import vn.mep.platform.kernel.ReportingUnavailableException;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.reporting.internal.ReportingErrorCode;

/**
 * Đường đọc duy nhất của mọi báo cáo: hỏi bộ nhớ 15 giây, không có thì đọc qua {@link ReportingQueries} (ADR 0060).
 * <p>
 * Khóa gồm doanh nghiệp, tên báo cáo, phạm vi được xem và tham số. Nhiều người cùng hỏi một khóa thì chỉ người đầu chạy câu truy vấn, trên
 * chính luồng của mình; người sau chờ kết quả đó. Dùng {@link AsyncCache} chứ không {@code cache.get(khóa, hàm)} đồng bộ, vì hàm đồng bộ
 * giữ khóa của bảng băm suốt câu truy vấn và làm khóa khác phải chờ theo. Lần đọc lỗi không được giữ.
 * <p>
 * Người gọi phải kiểm quyền và dựng {@link ReportScope} <b>trước</b> khi gọi.
 */
public class ReportReader {

    private final ReportingQueries queries;
    private final AsyncCache<Key, Snapshot<?>> cache;

    ReportReader(ReportingQueries queries, ReportCacheProperties properties, Ticker ticker) {
        this.queries = queries;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(properties.ttl())
                .maximumSize(properties.maxEntries())
                .ticker(ticker)
                .executor(Runnable::run)
                .buildAsync();
    }

    /**
     * @param report     tên báo cáo; mỗi tên luôn trả cùng một kiểu {@code T}
     * @param parameters mọi tham số ảnh hưởng tới kết quả, là {@code record} (so sánh theo giá trị)
     * @param query      câu truy vấn, chỉ đọc view của {@code bi}; kết quả phải bất biến vì nhiều người dùng chung
     * @throws BusinessException {@code MEP-BI-UNAVAILABLE} khi nguồn số liệu không đọc được
     */
    public <T> Snapshot<T> read(String report, ReportScope scope, Record parameters, Function<JdbcClient, T> query) {
        Key key = new Key(TenantContext.requireTenantId(), report, scope, parameters);
        CompletableFuture<Snapshot<?>> mine = new CompletableFuture<>();
        CompletableFuture<Snapshot<?>> running = cache.asMap().putIfAbsent(key, mine);
        if (running != null) {
            return await(running);
        }
        try {
            Snapshot<T> snapshot = queries.read(query);
            mine.complete(snapshot);
            return snapshot;
        } catch (ReportingUnavailableException unavailable) {
            BusinessException failure = new BusinessException(
                    ReportingErrorCode.UNAVAILABLE,
                    "Nguồn số liệu báo cáo đang không đọc được. Hãy thử lại sau ít phút.");
            failure.initCause(unavailable);
            mine.completeExceptionally(failure);
            throw failure;
        } catch (RuntimeException | Error failure) {
            // Hoàn tất bằng lỗi thì Caffeine tự gỡ mục này, lần hỏi sau đọc lại.
            mine.completeExceptionally(failure);
            throw failure;
        }
    }

    @SuppressWarnings("unchecked") // Cùng tên báo cáo thì cùng kiểu kết quả (điều kiện của read).
    private static <T> Snapshot<T> await(CompletableFuture<Snapshot<?>> running) {
        try {
            return (Snapshot<T>) running.join();
        } catch (CompletionException failed) {
            if (failed.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw failed;
        }
    }

    private record Key(UUID tenantId, String report, ReportScope scope, Record parameters) {}
}
