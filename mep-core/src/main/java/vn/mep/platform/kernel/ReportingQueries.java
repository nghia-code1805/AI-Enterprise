package vn.mep.platform.kernel;

import java.time.Instant;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Cổng đọc số liệu báo cáo trên kết nối chỉ đọc (role {@code mep_readonly}, trỏ được sang bản sao; ADR 0060). Chỉ module
 * {@code reporting} dùng, và chỉ đọc view của schema {@code bi}.
 * <p>
 * Mỗi lần gọi là một transaction chỉ đọc, {@code REPEATABLE READ}, có đặt {@code app.tenant_id} theo {@link TenantContext}: mọi câu
 * lệnh của một báo cáo thấy cùng một ảnh dữ liệu, của đúng một doanh nghiệp. Không tham gia transaction đang chạy của kết nối chính.
 */
public interface ReportingQueries {

    /**
     * Chạy {@code query} và trả kết quả kèm mốc thời gian của số liệu.
     *
     * @throws IllegalStateException        khi luồng hiện tại không có tenant (không trả kết quả rỗng)
     * @throws ReportingUnavailableException khi không đọc được: bản sao không với tới, chưa kiểm được quyền tài khoản, câu lệnh quá hạn
     *                                      hoặc bị bản sao hủy
     */
    <T> Snapshot<T> read(Function<JdbcClient, T> query);

    /**
     * Kết quả của một lần đọc.
     *
     * @param dataAsOf số liệu có đủ tới lúc này: giờ của giao dịch cuối đã phát lại (bản sao) hoặc giờ đọc (database chính). Có thể cũ hơn
     *                 thực tế khi hệ thống không có giao dịch mới, không bao giờ mới hơn
     */
    record Snapshot<T>(T value, Instant dataAsOf) {}
}
