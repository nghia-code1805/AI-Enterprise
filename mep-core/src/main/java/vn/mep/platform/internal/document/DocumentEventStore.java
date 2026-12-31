package vn.mep.platform.internal.document;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.Ids;

/**
 * Đọc và ghi lịch sử hành động của chứng từ ({@code plt.document_event}, ADR 0022) bằng SQL trong transaction đang chạy dưới
 * {@code TenantContext} của tenant. Dòng {@link DocumentAction#EDIT} do {@code DocumentEditListener} ghi riêng; ba hành động
 * còn lại do {@link DefaultDocumentLifecycle} ghi.
 */
@Component
class DocumentEventStore {

    private final JdbcClient jdbc;
    private final Clock clock;

    DocumentEventStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    void record(
            UUID tenantId,
            String documentType,
            UUID documentId,
            DocumentAction action,
            @Nullable Integer levelNo,
            UUID actorId,
            @Nullable String comment,
            boolean separationException) {
        jdbc.sql("""
                        insert into plt.document_event (id, tenant_id, document_type, document_id, action, level_no,
                            actor_id, occurred_at, comment, separation_exception)
                        values (:id, :tenant, :type, :document, :action, :level, :actor, :now, :comment, :exception)
                        """)
                .param("id", Ids.newId())
                .param("tenant", tenantId)
                .param("type", documentType)
                .param("document", documentId)
                .param("action", action.name())
                .param("level", levelNo)
                .param("actor", actorId)
                .param("now", Timestamp.from(clock.instant()))
                .param("comment", comment)
                .param("exception", separationException)
                .update();
    }

    /** Lịch sử của nhiều chứng từ cùng loại hoặc khác loại, mỗi chứng từ theo thứ tự ghi; chứng từ chưa có dòng nào thì không có khóa. */
    Map<UUID, List<DocumentEvent>> histories(Collection<String> documentTypes, Collection<UUID> documentIds) {
        Map<UUID, List<DocumentEvent>> histories = new HashMap<>();
        if (documentIds.isEmpty()) {
            return histories;
        }
        jdbc.sql("""
                        select document_id, action, level_no, actor_id, occurred_at, comment, separation_exception
                        from plt.document_event
                        where document_type in (:types) and document_id in (:documents)
                        order by seq
                        """)
                .param("types", documentTypes)
                .param("documents", documentIds)
                .query(rs -> {
                    histories
                            .computeIfAbsent(rs.getObject("document_id", UUID.class), id -> new ArrayList<>())
                            .add(read(rs));
                });
        return histories;
    }

    /** Lịch sử của một chứng từ theo thứ tự ghi. */
    List<DocumentEvent> history(String documentType, UUID documentId) {
        return jdbc.sql("""
                        select action, level_no, actor_id, occurred_at, comment, separation_exception
                        from plt.document_event
                        where document_type = :type and document_id = :document
                        order by seq
                        """)
                .param("type", documentType)
                .param("document", documentId)
                .query((rs, rowNum) -> read(rs))
                .list();
    }

    /** Chứng từ trong {@code documentIds} mà {@code userId} đã duyệt. */
    Set<UUID> approvedBy(UUID userId, String documentType, Collection<UUID> documentIds) {
        if (documentIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("""
                        select distinct document_id from plt.document_event
                        where document_type = :type and document_id in (:documents)
                            and action = 'APPROVE' and actor_id = :user
                        """)
                .param("type", documentType)
                .param("documents", documentIds)
                .param("user", userId)
                .query(UUID.class)
                .list());
    }

    private static DocumentEvent read(ResultSet rs) throws SQLException {
        int level = rs.getInt("level_no");
        @Nullable Integer levelNo = rs.wasNull() ? null : level;
        return new DocumentEvent(
                DocumentAction.valueOf(rs.getString("action")),
                levelNo,
                rs.getObject("actor_id", UUID.class),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getString("comment"),
                rs.getBoolean("separation_exception"));
    }
}
