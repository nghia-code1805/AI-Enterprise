package vn.mep.platform.internal.job;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Ids;

/**
 * Đọc ghi {@code plt.job_run}, bảng chung của mọi tenant (không có {@code tenant_id}, không RLS). Mỗi phương thức mở
 * <b>transaction riêng</b> ({@link Propagation#REQUIRES_NEW}): dòng {@code RUNNING} commit ngay khi job bắt đầu nên
 * nhìn thấy được từ ngoài, và dòng {@code FAILED} vẫn ghi được khi transaction của người gọi bị hủy.
 * <p>
 * Thời điểm do người gọi truyền (bean {@code Clock}); cột là {@code timestamptz} nên ghi theo UTC, cắt về micro giây cho
 * khớp độ chính xác của PostgreSQL.
 */
@Component
@Profile("worker")
public class JobRunStore {

    private final JdbcClient jdbc;

    public JobRunStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Ghi một lần chạy mới ở trạng thái {@code RUNNING} và trả id của nó. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID start(String jobName, String instanceId, Instant startedAt, @Nullable String traceId) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        insert into plt.job_run (id, job_name, instance_id, started_at, status, trace_id)
                        values (:id, :jobName, :instanceId, cast(:startedAt as timestamptz), 'RUNNING', :traceId)
                        """)
                .param("id", id)
                .param("jobName", jobName)
                .param("instanceId", instanceId)
                .param("startedAt", utc(startedAt))
                .param("traceId", traceId)
                .update();
        return id;
    }

    /** Job này đã có lần chạy thành công còn lưu vết. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean hasSucceeded(String jobName) {
        return jdbc.sql("select exists (select 1 from plt.job_run where job_name = :job and status = 'SUCCEEDED')")
                .param("job", jobName)
                .query(Boolean.class)
                .single();
    }

    /** Đánh dấu lần chạy {@code SUCCEEDED} kèm số dòng hay việc đã xử lý. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void succeed(UUID id, Instant finishedAt, long processedCount) {
        jdbc.sql("""
                        update plt.job_run
                        set status = 'SUCCEEDED', finished_at = cast(:finishedAt as timestamptz),
                            processed_count = :processedCount
                        where id = :id
                        """)
                .param("id", id)
                .param("finishedAt", utc(finishedAt))
                .param("processedCount", processedCount)
                .update();
    }

    /** Đánh dấu lần chạy {@code FAILED} kèm mô tả lỗi (người gọi đã cắt độ dài). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(UUID id, Instant finishedAt, String errorMessage) {
        jdbc.sql("""
                        update plt.job_run
                        set status = 'FAILED', finished_at = cast(:finishedAt as timestamptz), error_message = :errorMessage
                        where id = :id
                        """)
                .param("id", id)
                .param("finishedAt", utc(finishedAt))
                .param("errorMessage", errorMessage)
                .update();
    }

    /**
     * Xóa tối đa {@code batchSize} dòng bắt đầu <b>trước</b> {@code cutoff}, trả số đã xóa (nhỏ hơn {@code batchSize}
     * nghĩa là đã hết).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int deleteStartedBefore(Instant cutoff, int batchSize) {
        return jdbc.sql("""
                        delete from plt.job_run
                        where id in (
                            select id from plt.job_run
                            where started_at < cast(:cutoff as timestamptz)
                            order by started_at
                            limit :batchSize)
                        """)
                .param("cutoff", utc(cutoff))
                .param("batchSize", batchSize)
                .update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }
}
