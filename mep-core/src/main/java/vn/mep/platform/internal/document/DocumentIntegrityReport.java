package vn.mep.platform.internal.document;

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
 * Danh sách chứng từ đã ghi sổ bị phát hiện sửa ngầm ({@code plt.document_integrity_issue}, mục 12.2, ADR 0044) cho kế toán
 * trưởng hậu kiểm. Chỉ đọc, quyền {@code platform.document-integrity:read}.
 */
@Service
public class DocumentIntegrityReport {

    private final JdbcClient jdbc;

    DocumentIntegrityReport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Một lần phát hiện mã băm lệch. */
    public record DocumentIntegrityIssue(
            UUID id,
            String documentType,
            UUID documentId,
            @Nullable String docNo,
            String storedHash,
            String computedHash,
            Instant detectedAt) {}

    /** Trang sự cố, lọc theo loại chứng từ (có thể rỗng); sắp theo {@code detectedAt} (mặc định mới nhất trước), rồi {@code id}. */
    @PreAuthorize("hasAuthority('platform.document-integrity:read')")
    @Transactional(readOnly = true)
    public Page<DocumentIntegrityIssue> page(@Nullable String documentType, Pageable pageable) {
        String where = " where (cast(:type as varchar) is null or document_type = :type)";
        long total = jdbc.sql("select count(*) from plt.document_integrity_issue" + where)
                .param("type", documentType)
                .query(Long.class)
                .single();
        Sort.Order order = pageable.getSort().getOrderFor("detectedAt");
        String direction = order != null && order.isAscending() ? "asc" : "desc";
        List<DocumentIntegrityIssue> rows = jdbc.sql(
                        """
                        select id, document_type, document_id, doc_no, stored_hash, computed_hash, detected_at
                        from plt.document_integrity_issue
                        """ + where + " order by detected_at " + direction + ", id " + direction
                                + " limit :limit offset :offset")
                .param("type", documentType)
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, n) -> new DocumentIntegrityIssue(
                        rs.getObject("id", UUID.class),
                        rs.getString("document_type"),
                        rs.getObject("document_id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getString("stored_hash"),
                        rs.getString("computed_hash"),
                        rs.getTimestamp("detected_at").toInstant()))
                .list();
        return new PageImpl<>(rows, pageable, total);
    }
}
