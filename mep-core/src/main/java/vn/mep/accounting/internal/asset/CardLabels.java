package vn.mep.accounting.internal.asset;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelSource;

/** Mã và tên của thẻ tài sản cố định và thẻ chi phí chờ phân bổ cho {@code GET /api/labels/{kind}} (ADR 0072). */
@Configuration(proxyBeanMethods = false)
class CardLabels {

    @Bean
    LabelSource fixedAssetLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "FIXED_ASSET", "acc.fixed_asset");
    }

    @Bean
    LabelSource deferredExpenseLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "DEFERRED_EXPENSE", "acc.deferred_expense");
    }

    /** Thẻ đã hủy, đã ghi giảm hay đã kết thúc không chọn được ở chứng từ mới. */
    private record TableLabels(JdbcClient jdbc, String kind, String table) implements LabelSource {

        @Override
        public List<EntityLabel> labels(Collection<UUID> ids) {
            return jdbc.sql("select id, code, name, status <> 'ACTIVE' as inactive from " + table
                            + " where id in (:ids)")
                    .param("ids", ids)
                    .query((rs, row) -> new EntityLabel(
                            rs.getObject("id", UUID.class),
                            rs.getString("code"),
                            rs.getString("name"),
                            rs.getBoolean("inactive")))
                    .list();
        }
    }
}
