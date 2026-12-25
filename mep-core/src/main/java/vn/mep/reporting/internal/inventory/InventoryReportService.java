package vn.mep.reporting.internal.inventory;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.ReportingQueries.Snapshot;
import vn.mep.reporting.internal.inventory.InventoryTurnover.TurnoverAmounts;
import vn.mep.reporting.internal.inventory.InventoryTurnover.TurnoverRow;
import vn.mep.reporting.internal.inventory.SlowMovingStock.SlowMovingRow;
import vn.mep.reporting.internal.support.ReportReader;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;
import vn.mep.reporting.internal.support.ReportScopes;
import vn.mep.reporting.internal.support.ReportWorkbook;
import vn.mep.reporting.internal.support.ReportWorkbook.Column;

/** Báo cáo tồn kho (thiết kế GĐ 5 mục 5). Chỉ đọc. */
@Service
public class InventoryReportService {

    private static final String READ = "reporting.inventory:read";
    private static final String EXPORT = "reporting.inventory:export";
    private static final int MAX_IDLE_DAYS = 3650;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final ReportScopes scopes;
    private final ReportReader reader;
    private final Clock clock;

    InventoryReportService(ReportScopes scopes, ReportReader reader, Clock clock) {
        this.scopes = scopes;
        this.reader = reader;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('reporting.inventory:read')")
    public InventoryTurnover turnover(TurnoverFigures.Criteria criteria, PageQuery page) {
        ReportScope scope = scopes.resolve(READ, criteria.orgUnitId());
        Snapshot<TurnoverFigures> snapshot = turnover(criteria, scope);
        return new InventoryTurnover(
                snapshot.dataAsOf(),
                criteria.period().from(),
                criteria.period().to(),
                criteria.groupBy(),
                scope.costVisible(),
                TurnoverAmounts.of(snapshot.value().total(), criteria.period(), scope.costVisible()),
                ReportRows.page(rows(snapshot.value(), criteria, scope), page));
    }

    @PreAuthorize("hasAuthority('reporting.inventory:export')")
    public ReportWorkbook exportTurnover(TurnoverFigures.Criteria criteria) {
        ReportScope scope = scopes.resolve(EXPORT, criteria.orgUnitId());
        Snapshot<TurnoverFigures> snapshot = turnover(criteria, scope);
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (TurnoverRow row : rows(snapshot.value(), criteria, scope)) {
            rows.add(cells(row.code(), row.name(), row.amounts(), scope));
        }
        return new ReportWorkbook(
                "vong-quay-ton-kho-" + criteria.period().from() + "-"
                        + criteria.period().to(),
                "Vòng quay tồn kho",
                snapshot.value().conditions(),
                snapshot.dataAsOf(),
                CurrentUser.require().displayName(),
                List.of(
                        Column.text("Mã", 40),
                        Column.text(criteria.groupBy().label(), 40),
                        Column.money("Tồn đầu kỳ"),
                        Column.money("Tồn cuối kỳ"),
                        Column.money("Tồn bình quân"),
                        Column.money("Giá trị xuất"),
                        Column.quantity("Vòng quay"),
                        Column.quantity("Số ngày tồn")),
                rows,
                cells(
                        null,
                        "Tổng cộng",
                        TurnoverAmounts.of(snapshot.value().total(), criteria.period(), scope.costVisible()),
                        scope));
    }

    /** @throws BusinessException {@code MEP-API-VALIDATION} khi {@code days} ngoài 1–3650 */
    @PreAuthorize("hasAuthority('reporting.inventory:read')")
    public SlowMovingStock slowMoving(int days, @Nullable UUID orgUnitId, PageQuery page) {
        ReportScope scope = scopes.resolve(READ, orgUnitId);
        Snapshot<SlowMovingFigures> snapshot = slowMoving(days, orgUnitId, scope);
        List<SlowMovingRow> rows = snapshot.value().rows().stream()
                .map(item -> new SlowMovingRow(
                        item.itemId(),
                        item.code(),
                        item.name(),
                        item.quantity(),
                        item.uomCode(),
                        scope.costVisible() ? item.value() : null,
                        item.lastIssuedOn(),
                        item.lastReceivedOn()))
                .toList();
        return new SlowMovingStock(
                snapshot.dataAsOf(),
                days,
                scope.costVisible(),
                scope.costVisible() ? Amounts.vnd(snapshot.value().totalValue()) : null,
                ReportRows.page(rows, page));
    }

    @PreAuthorize("hasAuthority('reporting.inventory:export')")
    public ReportWorkbook exportSlowMoving(int days, @Nullable UUID orgUnitId) {
        ReportScope scope = scopes.resolve(EXPORT, orgUnitId);
        Snapshot<SlowMovingFigures> snapshot = slowMoving(days, orgUnitId, scope);
        List<List<@Nullable Object>> rows = new ArrayList<>();
        for (SlowMovingFigures.Item item : snapshot.value().rows()) {
            List<@Nullable Object> cells = new ArrayList<>();
            cells.add(item.code());
            cells.add(item.name());
            cells.add(item.quantity());
            cells.add(item.uomCode());
            cells.add(scope.costVisible() ? item.value() : ReportWorkbook.HIDDEN);
            cells.add(day(item.lastIssuedOn()));
            cells.add(day(item.lastReceivedOn()));
            rows.add(cells);
        }
        List<@Nullable Object> total = new ArrayList<>();
        total.add(null);
        total.add("Tổng cộng");
        total.add(null);
        total.add(null);
        total.add(scope.costVisible() ? snapshot.value().totalValue() : ReportWorkbook.HIDDEN);
        total.add(null);
        total.add(null);
        return new ReportWorkbook(
                "hang-cham-luan-chuyen-" + days + "-ngay",
                "Hàng chậm luân chuyển",
                snapshot.value().conditions(),
                snapshot.dataAsOf(),
                CurrentUser.require().displayName(),
                List.of(
                        Column.text("Mã", 40),
                        Column.text("Mặt hàng", 40),
                        Column.quantity("Số lượng tồn"),
                        Column.text("Đơn vị tính", 12),
                        Column.money("Giá trị tồn"),
                        Column.text("Xuất lần cuối", 14),
                        Column.text("Nhập lần cuối", 14)),
                rows,
                total);
    }

    private Snapshot<TurnoverFigures> turnover(TurnoverFigures.Criteria criteria, ReportScope scope) {
        return reader.read("inventory-turnover", scope, criteria, jdbc -> TurnoverFigures.read(jdbc, criteria, scope));
    }

    private Snapshot<SlowMovingFigures> slowMoving(int days, @Nullable UUID orgUnitId, ReportScope scope) {
        if (days < 1 || days > MAX_IDLE_DAYS) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Số ngày không hợp lệ.",
                    List.of(new FieldViolation("days", "phải từ 1 đến " + MAX_IDLE_DAYS)));
        }
        SlowMovingFigures.Criteria criteria =
                new SlowMovingFigures.Criteria(days, LocalDate.now(clock).minusDays(days), orgUnitId);
        return reader.read("slow-moving-stock", scope, criteria, jdbc -> SlowMovingFigures.read(jdbc, criteria, scope));
    }

    private static List<TurnoverRow> rows(
            TurnoverFigures figures, TurnoverFigures.Criteria criteria, ReportScope scope) {
        return figures.rows().stream()
                .map(group -> new TurnoverRow(
                        group.key(),
                        group.code(),
                        ReportRows.nameOf(group.key(), group.name()),
                        TurnoverAmounts.of(group.sums(), criteria.period(), scope.costVisible())))
                .toList();
    }

    private static List<@Nullable Object> cells(
            @Nullable String code, String name, TurnoverAmounts amounts, ReportScope scope) {
        List<@Nullable Object> cells = new ArrayList<>();
        cells.add(code);
        cells.add(name);
        cells.add(scope.costVisible() ? amounts.openingValue() : ReportWorkbook.HIDDEN);
        cells.add(scope.costVisible() ? amounts.closingValue() : ReportWorkbook.HIDDEN);
        cells.add(scope.costVisible() ? amounts.averageValue() : ReportWorkbook.HIDDEN);
        cells.add(scope.costVisible() ? amounts.issuedValue() : ReportWorkbook.HIDDEN);
        cells.add(amounts.turnover());
        cells.add(amounts.daysOnHand());
        return cells;
    }

    private static @Nullable String day(@Nullable LocalDate date) {
        return date == null ? null : DAY.format(date);
    }
}
