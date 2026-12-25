package vn.mep.hr.internal.payroll;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.payroll.PayrollCosts.CostLine;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/** Bảng {@code hr.payroll_cost_line}: ghi lúc tính hoặc lúc lập phiếu đảo, đọc lúc phát sự kiện hạch toán. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PayrollCostLines {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    PayrollCostLines(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    List<CostLine> of(UUID payrollId) {
        return jdbc.query(
                """
                select kind, account_code, org_unit_id, production_order_id, amount
                from hr.payroll_cost_line where payroll_id = :payroll order by line_no
                """,
                new MapSqlParameterSource("payroll", payrollId),
                (rs, n) -> new CostLine(
                        PayrollCosts.Kind.valueOf(rs.getString("kind")),
                        rs.getString("account_code"),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getObject("production_order_id", UUID.class),
                        rs.getBigDecimal("amount")));
    }

    /** Bảng lương chưa có dòng nào. Người ghi là người lập bảng lương, như các dòng kết quả khác. */
    void insert(Payroll payroll, List<CostLine> lines) {
        Timestamp now = Timestamp.from(clock.instant());
        UUID actor = Objects.requireNonNull(payroll.getCreatedBy(), "createdBy");
        List<SqlParameterSource> rows = new ArrayList<>();
        for (CostLine line : lines) {
            rows.add(new MapSqlParameterSource("id", Ids.newId())
                    .addValue("tenant", TenantContext.requireTenantId())
                    .addValue("payroll", payroll.requireId())
                    .addValue("no", rows.size() + 1)
                    .addValue("kind", line.kind().name())
                    .addValue("account", line.accountCode())
                    .addValue("unit", line.orgUnitId())
                    .addValue("order", line.productionOrderId())
                    .addValue("amount", line.amount())
                    .addValue("now", now)
                    .addValue("actor", actor));
        }
        jdbc.batchUpdate("""
                insert into hr.payroll_cost_line (id, tenant_id, payroll_id, line_no, kind, account_code, org_unit_id,
                    production_order_id, amount, version, created_at, created_by, updated_at, updated_by)
                values (:id, :tenant, :payroll, :no, :kind, :account, :unit, :order, :amount, 0, :now, :actor, :now, :actor)
                """, rows.toArray(SqlParameterSource[]::new));
    }
}
