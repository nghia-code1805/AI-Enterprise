package vn.mep.manufacturing.internal.shopfloor;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.PieceworkSource;

/** Cài {@link PieceworkSource}: tiền khoán của tháng từ phiếu báo công đoạn đã ghi sổ. */
@Component
class PieceworkTotals implements PieceworkSource {

    private final JdbcClient jdbc;

    PieceworkTotals(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PieceworkTotal> piecework(YearMonth month) {
        return jdbc.sql("""
                        select l.employee_id, r.org_unit_id, l.production_order_id,
                            sum(case when r.reversal_of_id is null then l.piece_amount else -l.piece_amount end) as amount,
                            sum(case when r.reversal_of_id is null then l.labor_hours else -l.labor_hours end) as hours
                        from mfg.operation_report_line l
                        join mfg.operation_report r on r.id = l.operation_report_id
                        where r.status = 'POSTED' and r.doc_date between :from and :to
                        group by l.employee_id, r.org_unit_id, l.production_order_id
                        order by l.employee_id, r.org_unit_id, l.production_order_id
                        """)
                .param("from", month.atDay(1))
                .param("to", month.atEndOfMonth())
                .query((rs, n) -> new PieceworkTotal(
                        rs.getObject("employee_id", UUID.class),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getObject("production_order_id", UUID.class),
                        rs.getBigDecimal("amount"),
                        rs.getBigDecimal("hours")))
                .list();
    }
}
