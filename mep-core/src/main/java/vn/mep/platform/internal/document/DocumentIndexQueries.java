package vn.mep.platform.internal.document;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.internal.document.DocumentTypeCatalog.DocumentType;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentParty;

/** Phần đọc {@code plt.document_index} dùng chung của hàng chờ và chứng từ của tôi. */
final class DocumentIndexQueries {

    private DocumentIndexQueries() {}

    static @Nullable DocumentParty party(ResultSet rs) throws SQLException {
        UUID id = rs.getObject("party_id", UUID.class);
        return id == null ? null : new DocumentParty(rs.getString("party_kind"), id);
    }

    /** Số tiền người này được thấy ở danh sách chung. */
    static @Nullable BigDecimal visibleAmount(CurrentUser user, DocumentType type, @Nullable BigDecimal amount) {
        String permission = type.amountPermission();
        boolean visible = !type.confidentialAmount() && (permission == null || user.hasPermission(permission));
        return visible ? amount : null;
    }
}
