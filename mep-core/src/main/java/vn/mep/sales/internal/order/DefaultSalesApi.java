package vn.mep.sales.internal.order;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.sales.SalesApi;

/** Cài đặt {@link SalesApi}. */
@Service
class DefaultSalesApi implements SalesApi {

    private final JdbcClient jdbc;

    DefaultSalesApi(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<OpenDemand> openDemand() {
        return jdbc.sql("""
                        select l.item_id, o.delivery_date, sum(l.base_quantity - l.delivered_quantity) as quantity
                        from sal.sales_order_line l join sal.sales_order o on o.id = l.sales_order_id
                        where o.status = 'APPROVED' and o.closed_at is null and l.base_quantity > l.delivered_quantity
                        group by l.item_id, o.delivery_date
                        """)
                .query((rs, row) -> new OpenDemand(
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("delivery_date", LocalDate.class),
                        rs.getBigDecimal("quantity")))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SalesOrderLineInfo> orderLine(UUID orderLineId) {
        return jdbc.sql("""
                        select l.id, l.item_id, o.status = 'APPROVED' and o.closed_at is null as is_open
                        from sal.sales_order_line l join sal.sales_order o on o.id = l.sales_order_id
                        where l.id = :id
                        """)
                .param("id", orderLineId)
                .query((rs, row) -> new SalesOrderLineInfo(
                        rs.getObject("id", UUID.class), rs.getObject("item_id", UUID.class), rs.getBoolean("is_open")))
                .optional();
    }
}
