package vn.mep.reporting.internal.sales;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.ReportingQueries.Snapshot;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportReader;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;
import vn.mep.reporting.internal.support.ReportScopes;
import vn.mep.reporting.internal.support.ReportWorkbook;
import vn.mep.reporting.internal.support.ReportWorkbook.Column;

/** Báo cáo doanh thu, lãi gộp và đối chiếu với sổ cái (thiết kế GĐ 5 mục 4). Chỉ đọc. */
@Service
public class SalesReportService {

    private static final String READ = "reporting.sales:read";
    private static final String EXPORT = "reporting.sales:export";

    private final ReportScopes scopes;
    private final ReportReader reader;

    SalesReportService(ReportScopes scopes, ReportReader reader) {
        this.scopes = scopes;
        this.reader = reader;
    }

    @PreAuthorize("hasAuthority('reporting.sales:read')")
    public SalesReport report(SalesFigures.Criteria criteria, PageQuery page) {
        ReportScope scope = scopes.resolve(READ, criteria.orgUnitId());
        Snapshot<SalesFigures> snapshot = figures(criteria, scope);
        List<SalesReport.SalesReportRow> rows = rows(snapshot.value(), criteria.groupBy(), scope.costVisible());
        return new SalesReport(
                snapshot.dataAsOf(),
                criteria.period().from(),
                criteria.period().to(),
                criteria.groupBy(),
                scope.costVisible(),
                SalesReport.SalesReportAmounts.of(snapshot.value().total(), scope.costVisible()),
                ReportRows.page(rows, page));
    }

    @PreAuthorize("hasAuthority('reporting.sales:export')")
    public ReportWorkbook export(SalesFigures.Criteria criteria) {
        ReportScope scope = scopes.resolve(EXPORT, criteria.orgUnitId());
        Snapshot<SalesFigures> snapshot = figures(criteria, scope);
        boolean byItem = criteria.groupBy() == SalesGrouping.ITEM;
        List<Column> columns = new ArrayList<>(
                List.of(Column.text("Mã", 40), Column.text(criteria.groupBy().label(), 40)));
        if (byItem) {
            columns.add(Column.quantity("Số lượng thuần"));
            columns.add(Column.text("Đơn vị tính", 12));
        }
        columns.addAll(List.of(
                Column.money("Doanh thu"),
                Column.money("Giảm trừ"),
                Column.money("Doanh thu thuần"),
                Column.money("Giá vốn"),
                Column.money("Lãi gộp"),
                Column.percent("Tỷ lệ lãi gộp (%)")));
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (SalesReport.SalesReportRow row : rows(snapshot.value(), criteria.groupBy(), scope.costVisible())) {
            rows.add(cells(byItem, row.code(), row.name(), row.quantity(), row.uomCode(), row.amounts(), scope));
        }
        ReportPeriod period = criteria.period();
        return new ReportWorkbook(
                "doanh-thu-lai-gop-" + period.from() + "-" + period.to(),
                "Báo cáo doanh thu và lãi gộp",
                snapshot.value().conditions(),
                snapshot.dataAsOf(),
                CurrentUser.require().displayName(),
                columns,
                rows,
                cells(
                        byItem,
                        null,
                        "Tổng cộng",
                        null,
                        null,
                        SalesReport.SalesReportAmounts.of(snapshot.value().total(), scope.costVisible()),
                        scope));
    }

    /** @throws BusinessException {@code MEP-API-FORBIDDEN} khi người xem không được xem cả doanh nghiệp */
    @PreAuthorize("hasAuthority('reporting.sales:read')")
    public SalesReconciliation reconcile(ReportPeriod period) {
        ReportScope scope = scopes.resolve(READ, null);
        if (!scope.wholeTenant()) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN,
                    "Đối chiếu với sổ cái cần quyền xem báo cáo doanh thu của cả doanh nghiệp.");
        }
        Snapshot<SalesReconciliation.Figures> snapshot = reader.read(
                "sales-reconciliation", scope, period, jdbc -> SalesReconciliation.Figures.read(jdbc, period));
        return SalesReconciliation.of(snapshot.value(), snapshot.dataAsOf(), period, scope.costVisible());
    }

    private Snapshot<SalesFigures> figures(SalesFigures.Criteria criteria, ReportScope scope) {
        return reader.read("sales", scope, criteria, jdbc -> SalesFigures.read(jdbc, criteria, scope));
    }

    private static List<SalesReport.SalesReportRow> rows(
            SalesFigures figures, SalesGrouping grouping, boolean costVisible) {
        return figures.rows().stream()
                .map(group -> SalesReport.SalesReportRow.of(group, grouping, costVisible))
                .toList();
    }

    private static List<@Nullable Object> cells(
            boolean byItem,
            @Nullable String code,
            String name,
            @Nullable BigDecimal quantity,
            @Nullable String uom,
            SalesReport.SalesReportAmounts amounts,
            ReportScope scope) {
        List<@Nullable Object> cells = new ArrayList<>();
        cells.add(code);
        cells.add(name);
        if (byItem) {
            cells.add(quantity);
            cells.add(uom);
        }
        cells.add(amounts.revenue());
        cells.add(amounts.reduction());
        cells.add(amounts.netRevenue());
        cells.add(scope.costVisible() ? amounts.cost() : ReportWorkbook.HIDDEN);
        cells.add(scope.costVisible() ? amounts.grossProfit() : ReportWorkbook.HIDDEN);
        cells.add(scope.costVisible() ? amounts.grossMarginPercent() : ReportWorkbook.HIDDEN);
        return cells;
    }
}
