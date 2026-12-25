package vn.mep.reporting.internal.overview;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ReportingQueries.Snapshot;
import vn.mep.reporting.internal.inventory.SlowMovingFigures;
import vn.mep.reporting.internal.overview.ReportOverview.CashOverview;
import vn.mep.reporting.internal.overview.ReportOverview.InventoryOverview;
import vn.mep.reporting.internal.overview.ReportOverview.ProductionOverview;
import vn.mep.reporting.internal.overview.ReportOverview.SalesOverview;
import vn.mep.reporting.internal.support.ReportReader;
import vn.mep.reporting.internal.support.ReportScope;
import vn.mep.reporting.internal.support.ReportScopes;

/** Trang tổng quan (thiết kế GĐ 5 mục 8). Mỗi nhóm một lần đọc theo phạm vi của quyền nhóm đó. */
@Service
public class ReportOverviewService {

    private static final int IDLE_DAYS = 90;

    private final ReportScopes scopes;
    private final ReportReader reader;
    private final Clock clock;

    ReportOverviewService(ReportScopes scopes, ReportReader reader, Clock clock) {
        this.scopes = scopes;
        this.reader = reader;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('reporting.sales:read') or hasAuthority('reporting.inventory:read')"
            + " or hasAuthority('reporting.production:read') or hasAuthority('reporting.cash:read')")
    public ReportOverview overview(@Nullable UUID orgUnitId) {
        Today today = new Today(LocalDate.now(clock));
        List<Instant> asOf = new ArrayList<>();
        SalesOverview sales = section("sales", orgUnitId, today, asOf, (jdbc, scope) -> sales(jdbc, scope, today));
        InventoryOverview inventory =
                section("inventory", orgUnitId, today, asOf, (jdbc, scope) -> inventory(jdbc, scope, today));
        ProductionOverview production =
                section("production", orgUnitId, today, asOf, (jdbc, scope) -> production(jdbc, scope, today));
        CashOverview cash = section("cash", orgUnitId, today, asOf, (jdbc, scope) -> cash(jdbc, scope, today));
        return new ReportOverview(Collections.min(asOf), today.day(), sales, inventory, production, cash);
    }

    private record Today(LocalDate day) {

        LocalDate monthStart() {
            return day.withDayOfMonth(1);
        }
    }

    private <T> @Nullable T section(
            String feature,
            @Nullable UUID orgUnitId,
            Today today,
            List<Instant> asOf,
            BiFunction<JdbcClient, ReportScope, T> query) {
        String permission = "reporting." + feature + ":read";
        if (!CurrentUser.require().hasPermission(permission)) {
            return null;
        }
        ReportScope scope = scopes.resolve(permission, orgUnitId);
        Snapshot<T> snapshot = reader.read("overview-" + feature, scope, today, jdbc -> query.apply(jdbc, scope));
        asOf.add(snapshot.dataAsOf());
        return snapshot.value();
    }

    private static SalesOverview sales(JdbcClient jdbc, ReportScope scope, Today today) {
        long uninvoiced = scope.bind(jdbc.sql("""
                        select count(*) from (select 1 from bi.delivery_invoicing where entry_date <= :today %s
                            group by delivery_line_id having sum(quantity) <> 0) open
                        """.formatted(scope.filter("org_unit_id"))))
                .param("today", today.day())
                .query(Long.class)
                .single();
        return scope.bind(jdbc.sql("""
                        select coalesce(sum(revenue - reduction) filter (where entry_date = :today), 0) as today,
                            coalesce(sum(revenue - reduction), 0) as month, coalesce(sum(revenue - reduction - cost), 0) as profit
                        from bi.sales_line where entry_date between :start and :today %s
                        """.formatted(scope.filter("org_unit_id"))))
                .param("today", today.day())
                .param("start", today.monthStart())
                .query((rs, n) -> new SalesOverview(
                        Amounts.vnd(rs.getBigDecimal("today")),
                        Amounts.vnd(rs.getBigDecimal("month")),
                        scope.costVisible() ? Amounts.vnd(rs.getBigDecimal("profit")) : null,
                        uninvoiced))
                .single();
    }

    private static InventoryOverview inventory(JdbcClient jdbc, ReportScope scope, Today today) {
        BigDecimal value = scope.bind(jdbc.sql("select coalesce(sum(value), 0) from bi.stock_on_hand where true"
                        + scope.filter("org_unit_id")))
                .query(BigDecimal.class)
                .single();
        return new InventoryOverview(
                scope.costVisible() ? Amounts.vnd(value) : null,
                SlowMovingFigures.count(jdbc, today.day().minusDays(IDLE_DAYS), scope));
    }

    private static ProductionOverview production(JdbcClient jdbc, ReportScope scope, Today today) {
        @Nullable
        BigDecimal scrap = scope.bind(jdbc.sql("""
                        select 100 * sum(rejected_quantity) / nullif(sum(good_quantity + rejected_quantity), 0) as percent
                        from bi.operation_output where entry_date between :start and :today %s
                        """.formatted(scope.filter("org_unit_id"))))
                .param("today", today.day())
                .param("start", today.monthStart())
                .query((rs, n) -> Optional.ofNullable(rs.getBigDecimal("percent")))
                .single()
                .orElse(null);
        return scope.bind(jdbc.sql("""
                        select count(*) as open, count(*) filter (where due_date < :today) as overdue
                        from bi.production_order where true %s
                        """.formatted(scope.filter("org_unit_id"))))
                .param("today", today.day())
                .query((rs, n) -> new ProductionOverview(
                        rs.getLong("open"),
                        rs.getLong("overdue"),
                        scrap == null ? null : Amounts.divide(scrap, BigDecimal.ONE, 2)))
                .single();
    }

    private static CashOverview cash(JdbcClient jdbc, ReportScope scope, Today today) {
        BigDecimal balance = scope.bind(
                        jdbc.sql("select coalesce(sum(debit - credit), 0) from bi.cash_line where entry_date <= :today"
                                + scope.filter("org_unit_id")))
                .param("today", today.day())
                .query(BigDecimal.class)
                .single();
        return scope.bind(jdbc.sql("""
                        select coalesce(sum(open_amount) filter (where system_code = '131' and side = 'DEBIT'), 0) as receivable,
                            coalesce(sum(open_amount) filter (where system_code = '331' and side = 'CREDIT'), 0) as payable
                        from bi.open_item where due_date < :today %s
                        """.formatted(scope.filter("org_unit_id"))))
                .param("today", today.day())
                .query((rs, n) -> new CashOverview(
                        Amounts.vnd(balance), rs.getBigDecimal("receivable"), rs.getBigDecimal("payable")))
                .single();
    }
}
