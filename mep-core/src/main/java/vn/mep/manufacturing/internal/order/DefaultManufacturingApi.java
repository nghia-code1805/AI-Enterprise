package vn.mep.manufacturing.internal.order;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.ManufacturingApi;

/** Cài đặt {@link ManufacturingApi}; không kiểm quyền, người gọi đã kiểm quyền của mình. */
@Service
class DefaultManufacturingApi implements ManufacturingApi {

    private final JdbcClient jdbc;

    DefaultManufacturingApi(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean orderExists(UUID productionOrderId) {
        return Boolean.TRUE.equals(
                jdbc.sql("select exists (select 1 from mfg.production_order where id = :id and status = 'APPROVED')")
                        .param("id", productionOrderId)
                        .query(Boolean.class)
                        .single());
    }
}
