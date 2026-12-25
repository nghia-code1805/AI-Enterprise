package vn.mep.reporting.internal.inventory;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.reporting.internal.support.ReportPeriod;

/** Báo cáo tồn kho; quyền kiểm ở {@link InventoryReportService}, tệp xuất đồng bộ. */
@RestController
@Profile("api")
@RequestMapping("/api/reports")
public class InventoryReportController {

    private final InventoryReportService service;

    InventoryReportController(InventoryReportService service) {
        this.service = service;
    }

    /** Vòng quay tồn kho từ tháng chứa {@code fromMonth} đến tháng chứa {@code toMonth} (tối đa 24 tháng). */
    @GetMapping("/inventory-turnover")
    public InventoryTurnover inventoryTurnover(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromMonth,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toMonth,
            @RequestParam TurnoverGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            PageQuery page) {
        return service.turnover(criteria(fromMonth, toMonth, groupBy, orgUnitId), page);
    }

    @GetMapping("/inventory-turnover/export")
    public ResponseEntity<byte[]> exportInventoryTurnover(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromMonth,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toMonth,
            @RequestParam TurnoverGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.exportTurnover(criteria(fromMonth, toMonth, groupBy, orgUnitId))
                .toResponse();
    }

    /** Mặt hàng còn tồn mà không có lần xuất nào trong {@code days} ngày gần nhất. */
    @GetMapping("/slow-moving-stock")
    public SlowMovingStock slowMovingStock(
            @RequestParam(defaultValue = "90") int days,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            PageQuery page) {
        return service.slowMoving(days, orgUnitId, page);
    }

    @GetMapping("/slow-moving-stock/export")
    public ResponseEntity<byte[]> exportSlowMovingStock(
            @RequestParam(defaultValue = "90") int days, @RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.exportSlowMoving(days, orgUnitId).toResponse();
    }

    private static TurnoverFigures.Criteria criteria(
            LocalDate fromMonth, LocalDate toMonth, TurnoverGrouping groupBy, @Nullable UUID orgUnitId) {
        return new TurnoverFigures.Criteria(ReportPeriod.ofMonths(fromMonth, toMonth), groupBy, orgUnitId);
    }
}
