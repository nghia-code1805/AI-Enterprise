package vn.mep.testsupport;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.Ids;

/** Giá thành đã chốt cho test của kho và xưởng, vốn chỉ cần biết tháng nào đã chốt (ADR 0052). */
public final class CostingFixtures {

    private CostingFixtures() {}

    /** Ghi thẳng một chứng từ giá thành rỗng đã ghi sổ cho {@code month}; gọi trong transaction của tenant. */
    public static void closeMonth(JdbcClient jdbc, UUID tenant, YearMonth month) {
        LocalDate end = month.atEndOfMonth();
        jdbc.sql("""
                        insert into acc.costing_run (id, tenant_id, org_unit_id, doc_date, status, period_year, period_month,
                            wip_method, total_cost, total_excluded, total_variance, description, version, created_at,
                            created_by, updated_at, updated_by)
                        values (:id, :tenant, :unit, :end, 'POSTED', :year, :month, 'MATERIAL', 0, 0, 0, 'Chốt giá thành (test)',
                            0, now(), :actor, now(), :actor)
                        """)
                .param("id", Ids.newId())
                .param("tenant", tenant)
                .param("unit", Ids.newId())
                .param("end", end)
                .param("year", month.getYear())
                .param("month", month.getMonthValue())
                .param("actor", Ids.newId())
                .update();
    }
}
