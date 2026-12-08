package vn.mep.platform.internal.document;

import java.sql.Timestamp;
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

/**
 * Báo cáo hậu kiểm các chứng từ đã duyệt bằng ngoại lệ tách nhiệm ({@code plt.separation_exception}, ADR 0022): không có cách
 * duyệt bằng ngoại lệ mà không lên báo cáo này. Chỉ đọc, quyền {@code platform.separation-exception:read}.
 */
@Service
public class SeparationExceptionReport {

    private final JdbcClient jdbc;

    SeparationExceptionReport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Một lần duyệt bằng ngoại lệ. */
    public record Entry(
            UUID id,
            String documentType,
            UUID documentId,
            int levelNo,
            UUID approverId,
            String conflicts,
            String reason,
            Instant approvedAt) {}

    /**
     * Trang báo cáo, lọc theo khoảng thời gian duyệt {@code [from, to)}, loại chứng từ và người duyệt (mỗi bộ lọc có thể
     * rỗng); sắp theo {@code approvedAt} (mặc định mới nhất trước), rồi {@code id}.
     */
    @PreAuthorize("hasAuthority('platform.separation-exception:read')")
    @Transactional(readOnly = true)
    public Page<Entry> page(
            @Nullable Instant from,
            @Nullable Instant to,
            @Nullable String documentType,
            @Nullable UUID approverId,
            Pageable pageable) {
        String where = """
                where (cast(:from as timestamptz) is null or approved_at >= :from)
                  and (cast(:to as timestamptz) is null or approved_at < :to)
                  and (cast(:type as varchar) is null or document_type = :type)
                  and (cast(:approver as uuid) is null or approver_id = :approver)
                """;
        Timestamp fromTs = from == null ? null : Timestamp.from(from);
        Timestamp toTs = to == null ? null : Timestamp.from(to);
        long total = jdbc.sql("select count(*) from plt.separation_exception " + where)
                .param("from", fromTs)
                .param("to", toTs)
                .param("type", documentType)
                .param("approver", approverId)
                .query(Long.class)
                .single();
        Sort.Order order = pageable.getSort().getOrderFor("approvedAt");
        String direction = order != null && order.isAscending() ? "asc" : "desc";
        List<Entry> rows = jdbc.sql("""
                        select id, document_type, document_id, level_no, approver_id, conflicts, reason, approved_at
                        from plt.separation_exception
                        """ + where + " order by approved_at " + direction + ", id " + direction
                        + " limit :limit offset :offset")
                .param("from", fromTs)
                .param("to", toTs)
                .param("type", documentType)
                .param("approver", approverId)
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, n) -> new Entry(
                        rs.getObject("id", UUID.class),
                        rs.getString("document_type"),
                        rs.getObject("document_id", UUID.class),
                        rs.getInt("level_no"),
                        rs.getObject("approver_id", UUID.class),
                        rs.getString("conflicts"),
                        rs.getString("reason"),
                        rs.getTimestamp("approved_at").toInstant()))
                .list();
        return new PageImpl<>(rows, pageable, total);
    }
}
