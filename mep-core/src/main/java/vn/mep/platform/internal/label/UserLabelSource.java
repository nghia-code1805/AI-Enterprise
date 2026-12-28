package vn.mep.platform.internal.label;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelSource;

/** Tên người dùng, để lịch sử chứng từ đọc được. */
@Component
class UserLabelSource implements LabelSource {

    private final JdbcClient jdbc;

    UserLabelSource(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String kind() {
        return "USER";
    }

    @Override
    public List<EntityLabel> labels(Collection<UUID> ids) {
        return jdbc.sql("select id, display_name, status from plt.app_user where id in (:ids)")
                .param("ids", ids)
                .query((rs, row) -> new EntityLabel(
                        rs.getObject("id", UUID.class),
                        null,
                        rs.getString("display_name"),
                        !"ACTIVE".equals(rs.getString("status"))))
                .list();
    }
}
