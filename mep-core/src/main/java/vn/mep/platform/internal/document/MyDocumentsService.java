package vn.mep.platform.internal.document;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentParty;

/**
 * Chứng từ do người đang đăng nhập lập và còn dở (ADR 0073), đọc từ mục lục. Không đòi quyền riêng: chỉ thấy chứng từ của chính mình.
 */
@Service
public class MyDocumentsService {

    /** Nhóm chứng từ của tôi. */
    public enum MyDocumentState {
        /** Nháp chưa trình lần nào, hoặc đang sửa mà chưa bị trả về. */
        DRAFT("d.status = 'DRAFT' and (e.action is null or e.action <> 'RETURN')"),
        /** Bị trả về, chưa trình lại. */
        RETURNED("d.status = 'DRAFT' and e.action = 'RETURN'"),
        /** Đang chờ người khác duyệt. */
        PENDING("d.status = 'PENDING_APPROVAL'");

        private final String condition;

        MyDocumentState(String condition) {
            this.condition = condition;
        }
    }

    /**
     * Một chứng từ của tôi.
     *
     * @param returnedBy    người trả về; chỉ có ở nhóm {@code RETURNED}, cùng giờ và ý kiến
     */
    public record MyDocument(
            String type,
            UUID id,
            @Nullable String summary,
            @Nullable DocumentParty party,
            UUID orgUnitId,
            LocalDate docDate,
            @Nullable BigDecimal amount,
            Instant updatedAt,
            @Nullable Instant submittedAt,
            @Nullable UUID returnedBy,
            @Nullable Instant returnedAt,
            @Nullable String returnComment) {}

    private static final String FROM = """
             from plt.document_index d
            left join lateral (
                select action, actor_id, occurred_at, comment from plt.document_event
                where document_type = d.document_type and document_id = d.id and action in ('SUBMIT', 'RETURN')
                order by seq desc limit 1) e on true
            where d.created_by = :me and\s""";

    private final JdbcClient jdbc;
    private final DocumentTypeCatalog types;

    MyDocumentsService(JdbcClient jdbc, DocumentTypeCatalog types) {
        this.jdbc = jdbc;
        this.types = types;
    }

    /** Mới sửa nhất trước. */
    @Transactional(readOnly = true)
    public Page<MyDocument> mine(MyDocumentState state, Pageable pageable) {
        CurrentUser user = CurrentUser.require();
        long total = jdbc.sql("select count(*)" + FROM + state.condition)
                .param("me", user.userId())
                .query(Long.class)
                .single();
        List<MyDocument> rows = jdbc.sql(
                        """
                        select d.document_type, d.id, d.summary, d.party_kind, d.party_id, d.org_unit_id, d.doc_date,
                            d.amount, d.updated_at, d.submitted_at, e.actor_id, e.occurred_at, e.comment
                        """ + FROM + state.condition + " order by d.updated_at desc, d.id limit :limit offset :offset")
                .param("me", user.userId())
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, row) -> read(rs, user, state == MyDocumentState.RETURNED))
                .list();
        return new PageImpl<>(rows, pageable, total);
    }

    private @Nullable BigDecimal visibleAmount(CurrentUser user, String type, @Nullable BigDecimal amount) {
        return types.find(type)
                .map(known -> DocumentIndexQueries.visibleAmount(user, known, amount))
                .orElse(null);
    }

    private MyDocument read(ResultSet rs, CurrentUser user, boolean returned) throws SQLException {
        String type = rs.getString("document_type");
        Timestamp submittedAt = rs.getTimestamp("submitted_at");
        return new MyDocument(
                type,
                rs.getObject("id", UUID.class),
                rs.getString("summary"),
                DocumentIndexQueries.party(rs),
                rs.getObject("org_unit_id", UUID.class),
                rs.getObject("doc_date", LocalDate.class),
                visibleAmount(user, type, rs.getBigDecimal("amount")),
                rs.getTimestamp("updated_at").toInstant(),
                submittedAt == null ? null : submittedAt.toInstant(),
                returned ? rs.getObject("actor_id", UUID.class) : null,
                returned ? rs.getTimestamp("occurred_at").toInstant() : null,
                returned ? rs.getString("comment") : null);
    }
}
