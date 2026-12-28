package vn.mep.masterdata.internal;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelSource;

/** Mã và tên của các danh mục cho {@code GET /api/labels/{kind}} (ADR 0072). */
@Configuration(proxyBeanMethods = false)
class MasterDataLabels {

    @Bean
    LabelSource orgUnitLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "ORG_UNIT", "md.org_unit");
    }

    @Bean
    LabelSource uomLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "UOM", "md.uom");
    }

    @Bean
    LabelSource warehouseLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "WAREHOUSE", "md.warehouse");
    }

    @Bean
    LabelSource locationLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "LOCATION", "md.location");
    }

    @Bean
    LabelSource itemLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "ITEM", "md.item");
    }

    @Bean
    LabelSource customerLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "CUSTOMER", "md.customer");
    }

    @Bean
    LabelSource supplierLabels(JdbcClient jdbc) {
        return new TableLabels(jdbc, "SUPPLIER", "md.supplier");
    }

    /** Bản nháp của khách hàng, nhà cung cấp không phải "ngừng dùng": chỉ {@code INACTIVE} và {@code CANCELLED} mới là. */
    private record TableLabels(JdbcClient jdbc, String kind, String table) implements LabelSource {

        @Override
        public List<EntityLabel> labels(Collection<UUID> ids) {
            return jdbc.sql("select id, code, name, status in ('INACTIVE', 'CANCELLED') as inactive from " + table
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
