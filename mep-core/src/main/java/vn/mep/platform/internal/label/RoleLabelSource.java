package vn.mep.platform.internal.label;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelSource;

/** Tên vai trò, để luồng duyệt đọc được khi người xem không có quyền xem vai trò. */
@Component
class RoleLabelSource implements LabelSource {

    private final JdbcClient jdbc;

    RoleLabelSource(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String kind() {
        return "ROLE";
    }

    @Override
    public List<EntityLabel> labels(Collection<UUID> ids) {
        return jdbc.sql("select id, name from plt.role where id in (:ids)")
                .param("ids", ids)
                .query((rs, row) -> new EntityLabel(rs.getObject("id", UUID.class), null, rs.getString("name"), false))
                .list();
    }
}
