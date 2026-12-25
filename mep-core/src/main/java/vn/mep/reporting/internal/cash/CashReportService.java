package vn.mep.reporting.internal.cash;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.ReportingQueries.Snapshot;
import vn.mep.reporting.internal.cash.CashFlowReport.CashFlowAmounts;
import vn.mep.reporting.internal.cash.CashFlowReport.CashFlowRow;
import vn.mep.reporting.internal.support.ReportConditions;
import vn.mep.reporting.internal.support.ReportReader;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;
import vn.mep.reporting.internal.support.ReportScopes;
import vn.mep.reporting.internal.support.ReportWorkbook;
import vn.mep.reporting.internal.support.ReportWorkbook.Column;

/** Báo cáo dòng tiền và dự kiến thu, chi (thiết kế GĐ 5 mục 7). Chỉ đọc. */
@Service
public class CashReportService {

    private static final String READ = "reporting.cash:read";
    private static final String EXPORT = "reporting.cash:export";

    private final ReportScopes scopes;
    private final ReportReader reader;
    private final Clock clock;

    CashReportService(ReportScopes scopes, ReportReader reader, Clock clock) {
        this.scopes = scopes;
        this.reader = reader;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('reporting.cash:read')")
    public CashFlowReport flow(CashFlowFigures.Criteria criteria, PageQuery page) {
        Snapshot<CashFlowFigures> snapshot = flow(criteria, scopes.resolve(READ, criteria.orgUnitId()));
        List<CashFlowRow> rows = snapshot.value().rows().stream()
                .map(group ->
                        new CashFlowRow(group.key(), group.code(), group.name(), CashFlowAmounts.of(group.flow())))
                .toList();
        return new CashFlowReport(
                snapshot.dataAsOf(),
                criteria.period().from(),
                criteria.period().to(),
                criteria.groupBy(),
                CashFlowAmounts.of(snapshot.value().total()),
                ReportRows.page(rows, page));
    }

    @PreAuthorize("hasAuthority('reporting.cash:export')")
    public ReportWorkbook exportFlow(CashFlowFigures.Criteria criteria) {
        Snapshot<CashFlowFigures> snapshot = flow(criteria, scopes.resolve(EXPORT, criteria.orgUnitId()));
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (CashFlowFigures.Group group : snapshot.value().rows()) {
            rows.add(cells(group.code(), group.name(), CashFlowAmounts.of(group.flow())));
        }
        return new ReportWorkbook(
                "dong-tien-" + criteria.period().from() + "-"
                        + criteria.period().to(),
                "Dòng tiền",
                snapshot.value().conditions(),
                snapshot.dataAsOf(),
                CurrentUser.require().displayName(),
                List.of(
                        Column.text("Mã", 40),
                        Column.text(criteria.groupBy().label(), 40),
                        Column.money("Đầu kỳ"),
                        Column.money("Thu"),
                        Column.money("Chi"),
                        Column.money("Chuyển nội bộ vào"),
                        Column.money("Chuyển nội bộ ra"),
                        Column.money("Cuối kỳ")),
                rows,
                cells(null, "Tổng cộng", CashFlowAmounts.of(snapshot.value().total())));
    }

    @PreAuthorize("hasAuthority('reporting.cash:read')")
    public CashForecast forecast(@Nullable UUID orgUnitId) {
        LocalDate today = LocalDate.now(clock);
        Snapshot<Forecast> snapshot = forecast(today, orgUnitId, scopes.resolve(READ, orgUnitId));
        return CashForecast.of(snapshot.value().figures(), snapshot.dataAsOf(), today);
    }

    @PreAuthorize("hasAuthority('reporting.cash:export')")
    public ReportWorkbook exportForecast(@Nullable UUID orgUnitId) {
        LocalDate today = LocalDate.now(clock);
        Snapshot<Forecast> snapshot = forecast(today, orgUnitId, scopes.resolve(EXPORT, orgUnitId));
        CashForecast forecast = CashForecast.of(snapshot.value().figures(), snapshot.dataAsOf(), today);
        List<List<@Nullable Object>> rows = new ArrayList<>();
        forecast.lines()
                .forEach(line -> rows.add(Arrays.asList(line.bucket().label(), line.receivable(), line.payable())));
        rows.add(Arrays.asList("Ứng trước (không cộng)", forecast.customerAdvances(), forecast.supplierAdvances()));
        List<String> conditions = new ArrayList<>(snapshot.value().conditions());
        conditions.addAll(forecast.notes());
        return new ReportWorkbook(
                "du-kien-thu-chi-" + today,
                "Dự kiến thu, chi từ công nợ đang mở",
                conditions,
                snapshot.dataAsOf(),
                CurrentUser.require().displayName(),
                List.of(Column.text("Hạn thanh toán", 40), Column.money("Phải thu"), Column.money("Phải trả")),
                rows,
                Arrays.asList("Tổng cộng", forecast.totalReceivable(), forecast.totalPayable()));
    }

    private Snapshot<CashFlowFigures> flow(CashFlowFigures.Criteria criteria, ReportScope scope) {
        return reader.read("cash-flow", scope, criteria, jdbc -> CashFlowFigures.read(jdbc, criteria, scope));
    }

    private Snapshot<Forecast> forecast(LocalDate today, @Nullable UUID orgUnitId, ReportScope scope) {
        return reader.read(
                "cash-forecast",
                scope,
                new ForecastCriteria(today, orgUnitId),
                jdbc -> Forecast.read(jdbc, today, orgUnitId, scope));
    }

    private record ForecastCriteria(
            LocalDate asOf, @Nullable UUID orgUnitId) {}

    private record Forecast(CashForecast.Figures figures, List<String> conditions) {

        static Forecast read(JdbcClient jdbc, LocalDate asOf, @Nullable UUID orgUnitId, ReportScope scope) {
            return new Forecast(
                    CashForecast.Figures.read(jdbc, asOf, scope),
                    ReportConditions.unit(jdbc, orgUnitId, scope).stream().toList());
        }
    }

    private static List<@Nullable Object> cells(@Nullable String code, String name, CashFlowAmounts amounts) {
        return Arrays.asList(
                code,
                name,
                amounts.opening(),
                amounts.receipts(),
                amounts.payments(),
                amounts.internalIn(),
                amounts.internalOut(),
                amounts.closing());
    }
}
