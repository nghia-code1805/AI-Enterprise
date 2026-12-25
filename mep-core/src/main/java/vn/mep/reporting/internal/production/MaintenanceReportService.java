package vn.mep.reporting.internal.production;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.ReportingQueries.Snapshot;
import vn.mep.reporting.internal.production.MaintenanceReport.MaintenanceAmounts;
import vn.mep.reporting.internal.production.MaintenanceReport.MaintenanceRow;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportReader;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;
import vn.mep.reporting.internal.support.ReportScopes;
import vn.mep.reporting.internal.support.ReportWorkbook;
import vn.mep.reporting.internal.support.ReportWorkbook.Column;

/** Báo cáo bảo trì theo thiết bị (thiết kế GĐ 5 lát 4 mục 7), dùng quyền của báo cáo sản xuất. Chỉ đọc. */
@Service
public class MaintenanceReportService {

    private final ReportScopes scopes;
    private final ReportReader reader;
    private final Clock clock;

    MaintenanceReportService(ReportScopes scopes, ReportReader reader, Clock clock) {
        this.scopes = scopes;
        this.reader = reader;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('reporting.production:read')")
    public MaintenanceReport maintenance(ReportPeriod period, @Nullable UUID orgUnitId, PageQuery page) {
        ReportScope scope = scopes.resolve(ProductionReportService.READ, orgUnitId);
        Snapshot<MaintenanceFigures> snapshot = read(period, orgUnitId, scope);
        MaintenanceFigures figures = snapshot.value();
        return new MaintenanceReport(
                snapshot.dataAsOf(),
                period.from(),
                period.to(),
                scope.costVisible(),
                MaintenanceReport.notes(figures.total().ongoing()),
                MaintenanceAmounts.of(figures.total(), scope.costVisible()),
                ReportRows.page(rows(figures, scope), page));
    }

    @PreAuthorize("hasAuthority('reporting.production:export')")
    public ReportWorkbook export(ReportPeriod period, @Nullable UUID orgUnitId) {
        ReportScope scope = scopes.resolve(ProductionReportService.EXPORT, orgUnitId);
        Snapshot<MaintenanceFigures> snapshot = read(period, orgUnitId, scope);
        MaintenanceFigures figures = snapshot.value();
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (MaintenanceRow row : rows(figures, scope)) {
            rows.add(cells(row.code(), row.name(), row.amounts(), scope.costVisible()));
        }
        return ProductionReportService.workbook(
                "bao-tri-thiet-bi",
                "Bảo trì thiết bị",
                period,
                snapshot,
                ProductionReportService.withNotes(
                        figures.conditions(),
                        MaintenanceReport.notes(figures.total().ongoing())),
                List.of(
                        Column.text("Mã", 40),
                        Column.text("Thiết bị", 40),
                        Column.quantity("Số lần hỏng"),
                        Column.quantity("Giờ mất"),
                        Column.quantity("Giờ bảo trì có kế hoạch"),
                        Column.quantity("Giờ mất trung bình mỗi lần hỏng"),
                        Column.quantity("Lần dừng chưa kết thúc"),
                        Column.quantity("Phiếu đúng hạn"),
                        Column.quantity("Phiếu quá hạn"),
                        Column.money("Phụ tùng"),
                        Column.money("Dịch vụ"),
                        Column.money("Tổng chi phí")),
                rows,
                cells(
                        null,
                        "Tổng cộng",
                        MaintenanceAmounts.of(figures.total(), scope.costVisible()),
                        scope.costVisible()));
    }

    private Snapshot<MaintenanceFigures> read(ReportPeriod period, @Nullable UUID orgUnitId, ReportScope scope) {
        MaintenanceFigures.Criteria criteria = new MaintenanceFigures.Criteria(period, LocalDate.now(clock), orgUnitId);
        return reader.read("maintenance", scope, criteria, jdbc -> MaintenanceFigures.read(jdbc, criteria, scope));
    }

    private static List<MaintenanceRow> rows(MaintenanceFigures figures, ReportScope scope) {
        return figures.rows().stream()
                .map(machine -> new MaintenanceRow(
                        machine.equipmentId(),
                        machine.code(),
                        machine.name(),
                        MaintenanceAmounts.of(machine.numbers(), scope.costVisible())))
                .toList();
    }

    private static List<@Nullable Object> cells(
            @Nullable String code, String name, MaintenanceAmounts amounts, boolean costVisible) {
        return Arrays.asList(
                code,
                name,
                amounts.breakdowns(),
                amounts.lostHours(),
                amounts.maintenanceHours(),
                amounts.averageBreakdownHours(),
                amounts.ongoingDowntimes(),
                amounts.onTimeOrders(),
                amounts.lateOrders(),
                costVisible ? amounts.partsCost() : ReportWorkbook.HIDDEN,
                costVisible ? amounts.serviceCost() : ReportWorkbook.HIDDEN,
                costVisible ? amounts.totalCost() : ReportWorkbook.HIDDEN);
    }
}
