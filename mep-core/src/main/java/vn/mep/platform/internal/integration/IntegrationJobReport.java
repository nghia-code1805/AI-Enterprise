package vn.mep.platform.internal.integration;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Danh sách việc tích hợp của doanh nghiệp để theo dõi (ADR 0049). Chỉ đọc; không trả nội dung gửi đi. */
@Service
public class IntegrationJobReport {

    private final JdbcClient jdbc;

    IntegrationJobReport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Một việc tích hợp. */
    public record IntegrationJobView(
            UUID id,
            String jobType,
            String sourceDocType,
            UUID sourceDocId,
            IntegrationJobStatus status,
            int attempts,
            Instant nextAttemptAt,
            @Nullable String lastError,
            Instant createdAt,
            Instant updatedAt) {}

    /** Trang việc, lọc theo trạng thái (có thể rỗng); sắp theo {@code createdAt} (mặc định mới nhất trước), rồi {@code id}. */
    @PreAuthorize("hasAuthority('platform.integration-job:read')")
    @Transactional(readOnly = true)
    public Page<IntegrationJobView> page(@Nullable IntegrationJobStatus status, Pageable pageable) {
        String where = " where (cast(:status as text) is null or status = :status)";
        String statusName = status == null ? null : status.name();
        long total = jdbc.sql("select count(*) from plt.integration_job" + where)
                .param("status", statusName)
                .query(Long.class)
                .single();
        Sort.Order order = pageable.getSort().getOrderFor("createdAt");
        String direction = order != null && order.isAscending() ? "asc" : "desc";
        List<IntegrationJobView> rows = jdbc.sql("""
                        select id, job_type, source_doc_type, source_doc_id, status, attempts, next_attempt_at, last_error,
                               created_at, updated_at
                        from plt.integration_job
                        """ + where + " order by created_at " + direction + ", id " + direction
                        + " limit :limit offset :offset")
                .param("status", statusName)
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, n) -> new IntegrationJobView(
                        rs.getObject("id", UUID.class),
                        rs.getString("job_type"),
                        rs.getString("source_doc_type"),
                        rs.getObject("source_doc_id", UUID.class),
                        IntegrationJobStatus.valueOf(rs.getString("status")),
                        rs.getInt("attempts"),
                        rs.getTimestamp("next_attempt_at").toInstant(),
                        rs.getString("last_error"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .list();
        return new PageImpl<>(rows, pageable, total);
    }
}
