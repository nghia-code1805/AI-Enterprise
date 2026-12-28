package vn.mep.platform.internal.document;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.document.DocumentTypeCatalog.DocumentType;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelSource;

/**
 * Số và diễn giải của chứng từ, để liên kết giữa các chứng từ hiện số thay cho id (ADR 0073). Người không xem được loại chứng từ đó,
 * hoặc ở ngoài phạm vi, chỉ nhận số.
 */
@Component
class DocumentLabelSource implements LabelSource {

    private final JdbcClient jdbc;
    private final DocumentTypeCatalog types;
    private final DataScopes scopes;

    DocumentLabelSource(JdbcClient jdbc, DocumentTypeCatalog types, DataScopes scopes) {
        this.jdbc = jdbc;
        this.types = types;
        this.scopes = scopes;
    }

    @Override
    public String kind() {
        return "DOCUMENT";
    }

    @Override
    public List<EntityLabel> labels(Collection<UUID> ids) {
        CurrentUser user = CurrentUser.require();
        Map<String, DataScope> readable = scopes.of(types.all().stream()
                .map(DocumentType::readPermission)
                .filter(user::hasPermission)
                .collect(Collectors.toSet()));
        return jdbc.sql("select id, document_type, org_unit_id, doc_no, summary from plt.document_index"
                        + " where id in (:ids)")
                .param("ids", ids)
                .query((rs, row) -> {
                    // Loại không còn trong hệ thống (bản cũ để lại) thì coi như không được đọc, không làm hỏng cả lần
                    // tra.
                    DataScope scope = types.find(rs.getString("document_type"))
                            .map(type -> readable.get(type.readPermission()))
                            .orElse(null);
                    boolean visible = scope != null && scope.contains(rs.getObject("org_unit_id", UUID.class));
                    String summary = rs.getString("summary");
                    return new EntityLabel(
                            rs.getObject("id", UUID.class),
                            rs.getString("doc_no"),
                            visible && summary != null ? summary : "",
                            false);
                })
                .list();
    }
}
