package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.ReportingQueries.Snapshot;
import vn.mep.reporting.internal.production.EquipmentEfficiency.EquipmentRow;
import vn.mep.reporting.internal.production.LaborCostReport.LaborCostRow;
import vn.mep.reporting.internal.production.ScrapReport.ScrapAmounts;
import vn.mep.reporting.internal.production.ScrapReport.ScrapRow;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportReader;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;
import vn.mep.reporting.internal.support.ReportScopes;
import vn.mep.reporting.internal.support.ReportWorkbook;
import vn.mep.reporting.internal.support.ReportWorkbook.Column;

/** Báo cáo sản xuất (thiết kế GĐ 5 mục 6). Chỉ đọc. */
@Service
public class ProductionReportService {

    static final String READ = "reporting.production:read";
    static final String EXPORT = "reporting.production:export";

    private final ReportScopes scopes;
    private final ReportReader reader;

    ProductionReportService(ReportScopes scopes, ReportReader reader) {
        this.scopes = scopes;
        this.reader = reader;
    }

    @PreAuthorize("hasAuthority('reporting.production:read')")
    public ScrapReport scrap(ScrapFigures.Criteria criteria, PageQuery page) {
        Snapshot<ScrapFigures> snapshot = scrap(criteria, scopes.resolve(READ, criteria.orgUnitId()));
        return new ScrapReport(
                snapshot.dataAsOf(),
                criteria.period().from(),
                criteria.period().to(),
                criteria.groupBy(),
                ScrapAmounts.of(snapshot.value().total()),
                ReportRows.page(rows(snapshot.value()), page));
    }

    @PreAuthorize("hasAuthority('reporting.production:export')")
    public ReportWorkbook exportScrap(ScrapFigures.Criteria criteria) {
        Snapshot<ScrapFigures> snapshot = scrap(criteria, scopes.resolve(EXPORT, criteria.orgUnitId()));
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (ScrapRow row : rows(snapshot.value())) {
            rows.add(cells(row.code(), row.name(), row.amounts()));
        }
        return workbook(
                "ty-le-phe-pham",
                "Tỷ lệ phế phẩm",
                criteria.period(),
                snapshot,
                snapshot.value().conditions(),
                List.of(
                        Column.text("Mã", 40),
                        Column.text(criteria.groupBy().label(), 40),
                        Column.quantity("Số đạt"),
                        Column.quantity("Số hỏng"),
                        Column.percent("Tỷ lệ phế phẩm (%)")),
                rows,
                cells(null, "Tổng cộng", ScrapAmounts.of(snapshot.value().total())));
    }

    @PreAuthorize("hasAuthority('reporting.production:read')")
    public LaborCostReport laborCost(LaborCostFigures.Criteria criteria, PageQuery page) {
        ReportScope scope = scopes.resolve(READ, criteria.orgUnitId());
        Snapshot<LaborCostFigures> snapshot = laborCost(criteria, scope);
        return new LaborCostReport(
                snapshot.dataAsOf(),
                criteria.period().from(),
                criteria.period().to(),
                scope.costVisible(),
                LaborCostReport.NOTES,
                scope.costVisible() ? Amounts.vnd(snapshot.value().totalCost()) : null,
                ReportRows.page(rows(snapshot.value(), scope), page));
    }

    @PreAuthorize("hasAuthority('reporting.production:export')")
    public ReportWorkbook exportLaborCost(LaborCostFigures.Criteria criteria) {
        ReportScope scope = scopes.resolve(EXPORT, criteria.orgUnitId());
        Snapshot<LaborCostFigures> snapshot = laborCost(criteria, scope);
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (LaborCostRow row : rows(snapshot.value(), scope)) {
            rows.add(Arrays.asList(
                    row.code(),
                    row.name(),
                    row.receivedQuantity(),
                    row.uomCode(),
                    scope.costVisible() ? row.laborCost() : ReportWorkbook.HIDDEN,
                    scope.costVisible() ? row.costPerUnit() : ReportWorkbook.HIDDEN));
        }
        return workbook(
                "chi-phi-nhan-cong",
                "Chi phí nhân công trên một sản phẩm",
                criteria.period(),
                snapshot,
                withNotes(snapshot.value().conditions(), LaborCostReport.NOTES),
                List.of(
                        Column.text("Mã", 40),
                        Column.text("Mặt hàng", 40),
                        Column.quantity("Số nhập kho"),
                        Column.text("Đơn vị tính", 12),
                        Column.money("Chi phí nhân công"),
                        Column.money("Trên một sản phẩm")),
                rows,
                Arrays.asList(
                        null,
                        "Tổng cộng",
                        null,
                        null,
                        scope.costVisible() ? snapshot.value().totalCost() : ReportWorkbook.HIDDEN,
                        null));
    }

    @PreAuthorize("hasAuthority('reporting.production:read')")
    public EquipmentEfficiency equipment(EquipmentFigures.Criteria criteria, PageQuery page) {
        Snapshot<EquipmentFigures> snapshot = equipment(criteria, scopes.resolve(READ, criteria.orgUnitId()));
        return new EquipmentEfficiency(
                snapshot.dataAsOf(),
                criteria.period().from(),
                criteria.period().to(),
                snapshot.value().ongoing(),
                EquipmentEfficiency.notes(snapshot.value()),
                ReportRows.page(
                        snapshot.value().rows().stream().map(EquipmentRow::of).toList(), page));
    }

    @PreAuthorize("hasAuthority('reporting.production:export')")
    public ReportWorkbook exportEquipment(EquipmentFigures.Criteria criteria) {
        Snapshot<EquipmentFigures> snapshot = equipment(criteria, scopes.resolve(EXPORT, criteria.orgUnitId()));
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (EquipmentFigures.Center center : snapshot.value().rows()) {
            EquipmentRow row = EquipmentRow.of(center);
            rows.add(Arrays.asList(
                    row.code(),
                    row.name(),
                    row.plannedHours(),
                    row.standardMachineHours(),
                    row.reportedMachineHours(),
                    row.lostHours(),
                    row.plannedStopHours(),
                    row.unexplainedHours(),
                    row.availabilityPercent(),
                    row.performancePercent(),
                    row.goodQuantity(),
                    row.rejectedQuantity(),
                    row.qualityPercent(),
                    row.oeePercent()));
        }
        return workbook(
                "hieu-suat-thiet-bi",
                "Hiệu suất thiết bị",
                criteria.period(),
                snapshot,
                withNotes(snapshot.value().conditions(), EquipmentEfficiency.notes(snapshot.value())),
                List.of(
                        Column.text("Mã", 40),
                        Column.text("Trung tâm công việc", 40),
                        Column.quantity("Giờ kế hoạch"),
                        Column.quantity("Giờ máy chuẩn"),
                        Column.quantity("Giờ máy đã báo"),
                        Column.quantity("Giờ mất"),
                        Column.quantity("Giờ dừng có kế hoạch"),
                        Column.quantity("Giờ chưa rõ lý do"),
                        Column.percent("Khả dụng (%)"),
                        Column.percent("Hiệu suất (%)"),
                        Column.quantity("Số đạt"),
                        Column.quantity("Số hỏng"),
                        Column.percent("Chất lượng (%)"),
                        Column.percent("OEE (%)")),
                rows,
                null);
    }

    private Snapshot<ScrapFigures> scrap(ScrapFigures.Criteria criteria, ReportScope scope) {
        return reader.read("scrap", scope, criteria, jdbc -> ScrapFigures.read(jdbc, criteria, scope));
    }

    private Snapshot<LaborCostFigures> laborCost(LaborCostFigures.Criteria criteria, ReportScope scope) {
        return reader.read("labor-cost", scope, criteria, jdbc -> LaborCostFigures.read(jdbc, criteria, scope));
    }

    private Snapshot<EquipmentFigures> equipment(EquipmentFigures.Criteria criteria, ReportScope scope) {
        return reader.read(
                "equipment-efficiency", scope, criteria, jdbc -> EquipmentFigures.read(jdbc, criteria, scope));
    }

    private static List<ScrapRow> rows(ScrapFigures figures) {
        return figures.rows().stream()
                .map(group -> new ScrapRow(
                        group.key(),
                        group.code(),
                        ReportRows.nameOf(group.key(), group.name()),
                        ScrapAmounts.of(group.output())))
                .toList();
    }

    private static List<LaborCostRow> rows(LaborCostFigures figures, ReportScope scope) {
        return figures.rows().stream()
                .map(item -> new LaborCostRow(
                        item.itemId(),
                        item.code(),
                        item.name(),
                        item.received(),
                        item.uomCode(),
                        scope.costVisible() ? Amounts.vnd(item.cost()) : null,
                        scope.costVisible() ? perUnit(item) : null))
                .toList();
    }

    private static @Nullable BigDecimal perUnit(LaborCostFigures.Item item) {
        return item.received().signum() > 0 ? Amounts.divide(item.cost(), item.received(), Amounts.VND_SCALE) : null;
    }

    private static List<@Nullable Object> cells(@Nullable String code, String name, ScrapAmounts amounts) {
        return Arrays.asList(code, name, amounts.goodQuantity(), amounts.rejectedQuantity(), amounts.scrapPercent());
    }

    static List<String> withNotes(List<String> conditions, List<String> notes) {
        List<String> lines = new ArrayList<>(conditions);
        lines.addAll(notes);
        return lines;
    }

    static ReportWorkbook workbook(
            String name,
            String title,
            ReportPeriod period,
            Snapshot<?> snapshot,
            List<String> conditions,
            List<Column> columns,
            List<List<@Nullable Object>> rows,
            @Nullable List<@Nullable Object> total) {
        return new ReportWorkbook(
                name + "-" + period.from() + "-" + period.to(),
                title,
                conditions,
                snapshot.dataAsOf(),
                CurrentUser.require().displayName(),
                columns,
                rows,
                total);
    }
}
