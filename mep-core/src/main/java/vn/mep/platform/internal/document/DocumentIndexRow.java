package vn.mep.platform.internal.document;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.SeparationLevel;

/** Một dòng của mục lục {@code plt.document_index} (ADR 0073) dựng từ chứng từ, và câu ghi của nó. */
record DocumentIndexRow(
        UUID id,
        UUID tenantId,
        String documentType,
        UUID orgUnitId,
        LocalDate docDate,
        @Nullable String docNo,
        DocumentStatus status,
        @Nullable String summary,
        @Nullable DocumentParty party,
        @Nullable BigDecimal amount,
        SeparationLevel separationLevel,
        int extraLevels,
        String approvalFlowType,
        boolean requiresConfiguredFlow,
        long docVersion,
        UUID createdBy,
        Instant updatedAt) {

    /** Độ dài diễn giải giữ lại: đủ cho một dòng danh sách, bản đầy đủ nằm ở chứng từ. */
    static final int SUMMARY_LENGTH = 200;

    /**
     * Chỉ ghi đè khi bản đang có không mới hơn: việc so ban đêm đọc chứng từ rồi mới ghi, giữa chừng người dùng có thể đã sửa. Người và
     * giờ trình lấy từ lịch sử của chính transaction này.
     */
    private static final String UPSERT = """
            insert into plt.document_index as i (id, tenant_id, document_type, org_unit_id, doc_date, doc_no, status,
                summary, party_kind, party_id, amount, separation_level, extra_levels, approval_flow_type,
                requires_configured_flow, doc_version, created_by, updated_at, submitted_by, submitted_at)
            select cast(? as uuid), cast(? as uuid), cast(? as varchar), cast(? as uuid), cast(? as date),
                cast(? as varchar), cast(? as text), cast(? as varchar), cast(? as varchar), cast(? as uuid),
                cast(? as numeric), cast(? as varchar), cast(? as integer), cast(? as varchar), cast(? as boolean),
                cast(? as bigint), cast(? as uuid), cast(? as timestamptz), e.actor_id, e.occurred_at
            from (select 1) one
            left join lateral (
                select actor_id, occurred_at from plt.document_event
                where document_type = cast(? as varchar) and document_id = cast(? as uuid) and action = 'SUBMIT'
                order by seq desc limit 1) e on cast(? as boolean)
            on conflict (id) do update set org_unit_id = excluded.org_unit_id, doc_date = excluded.doc_date,
                doc_no = excluded.doc_no, status = excluded.status, summary = excluded.summary,
                party_kind = excluded.party_kind, party_id = excluded.party_id, amount = excluded.amount,
                separation_level = excluded.separation_level, extra_levels = excluded.extra_levels,
                approval_flow_type = excluded.approval_flow_type,
                requires_configured_flow = excluded.requires_configured_flow, doc_version = excluded.doc_version,
                updated_at = excluded.updated_at, submitted_by = excluded.submitted_by,
                submitted_at = excluded.submitted_at
            where i.doc_version <= excluded.doc_version
            """;

    static DocumentIndexRow of(DocumentEntity document) {
        return new DocumentIndexRow(
                document.requireId(),
                Objects.requireNonNull(document.getTenantId(), "tenantId"),
                document.documentType(),
                document.getOrgUnitId(),
                document.getDocDate(),
                document.getDocNo(),
                document.getStatus(),
                shorten(document.documentSummary()),
                document.documentParty(),
                document.confidentialAmount() ? null : document.approvalAmount(),
                document.separationLevel(),
                document.extraApprovalLevels(),
                document.approvalFlowType(),
                document.requiresConfiguredFlow(),
                Objects.requireNonNull(document.getVersion(), "version"),
                Objects.requireNonNull(document.getCreatedBy(), "createdBy"),
                Objects.requireNonNull(document.getUpdatedAt(), "updatedAt"));
    }

    static @Nullable String shorten(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String line = text.strip().replaceAll("\\s+", " ");
        if (line.codePointCount(0, line.length()) <= SUMMARY_LENGTH) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, SUMMARY_LENGTH - 1)) + "…";
    }

    static void upsert(Connection connection, List<DocumentIndexRow> rows) throws SQLException {
        if (rows.isEmpty()) {
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement(UPSERT)) {
            for (DocumentIndexRow row : rows) {
                row.bind(statement);
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    static void delete(Connection connection, Collection<UUID> ids) throws SQLException {
        if (ids.isEmpty()) {
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement("delete from plt.document_index where id = ?")) {
            for (UUID id : ids) {
                statement.setObject(1, id);
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private void bind(PreparedStatement statement) throws SQLException {
        int at = 0;
        statement.setObject(++at, id);
        statement.setObject(++at, tenantId);
        statement.setString(++at, documentType);
        statement.setObject(++at, orgUnitId);
        statement.setObject(++at, docDate);
        statement.setString(++at, docNo);
        statement.setString(++at, status.name());
        statement.setString(++at, summary);
        statement.setString(++at, party == null ? null : party.kind());
        statement.setObject(++at, party == null ? null : party.id(), Types.OTHER);
        statement.setBigDecimal(++at, amount);
        statement.setString(++at, separationLevel.name());
        statement.setInt(++at, extraLevels);
        statement.setString(++at, approvalFlowType);
        statement.setBoolean(++at, requiresConfiguredFlow);
        statement.setLong(++at, docVersion);
        statement.setObject(++at, createdBy);
        statement.setObject(++at, OffsetDateTime.ofInstant(updatedAt, ZoneOffset.UTC));
        statement.setString(++at, documentType);
        statement.setObject(++at, id);
        statement.setBoolean(++at, status == DocumentStatus.PENDING_APPROVAL);
    }
}
