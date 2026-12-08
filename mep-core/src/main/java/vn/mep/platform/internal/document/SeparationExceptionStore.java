package vn.mep.platform.internal.document;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.Ids;

/** Ghi {@code plt.separation_exception}: mỗi lần duyệt bằng ngoại lệ tách nhiệm một dòng, lên báo cáo hậu kiểm (ADR 0022). */
@Component
class SeparationExceptionStore {

    private final JdbcClient jdbc;
    private final Clock clock;

    SeparationExceptionStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    void record(
            UUID tenantId,
            String documentType,
            UUID documentId,
            int levelNo,
            UUID approverId,
            Set<DocumentAction> conflicts,
            String reason) {
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                        insert into plt.separation_exception (id, tenant_id, document_type, document_id, level_no,
                            approver_id, conflicts, reason, approved_at, created_at, created_by)
                        values (:id, :tenant, :type, :document, :level, :approver, :conflicts, :reason, :now, :now, :approver)
                        """)
                .param("id", Ids.newId())
                .param("tenant", tenantId)
                .param("type", documentType)
                .param("document", documentId)
                .param("level", levelNo)
                .param("approver", approverId)
                .param("conflicts", conflicts.stream().map(Enum::name).collect(Collectors.joining(",")))
                .param("reason", reason)
                .param("now", now)
                .update();
    }
}
