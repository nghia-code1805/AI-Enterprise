package vn.mep.reporting.internal.production;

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

/** Báo cáo sản xuất; quyền kiểm ở {@link ProductionReportService} và {@link MaintenanceReportService}, tệp xuất đồng bộ. */
@RestController
@Profile("api")
@RequestMapping("/api/reports")
public class ProductionReportController {

    private final ProductionReportService service;
    private final MaintenanceReportService maintenance;

    ProductionReportController(ProductionReportService service, MaintenanceReportService maintenance) {
        this.service = service;
        this.maintenance = maintenance;
    }

    /** Tỷ lệ phế phẩm từ {@code from} đến {@code to} (bao gồm hai đầu, tối đa 24 tháng). */
    @GetMapping("/scrap")
    public ScrapReport scrap(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam ScrapGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            PageQuery page) {
        return service.scrap(new ScrapFigures.Criteria(ReportPeriod.of(from, to), groupBy, orgUnitId), page);
    }

    @GetMapping("/scrap/export")
    public ResponseEntity<byte[]> exportScrap(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam ScrapGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.exportScrap(new ScrapFigures.Criteria(ReportPeriod.of(from, to), groupBy, orgUnitId))
                .toResponse();
    }

    /** Chi phí nhân công trên một sản phẩm từ tháng chứa {@code fromMonth} đến tháng chứa {@code toMonth}. */
    @GetMapping("/labor-cost")
    public LaborCostReport laborCost(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromMonth,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toMonth,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            PageQuery page) {
        return service.laborCost(
                new LaborCostFigures.Criteria(ReportPeriod.ofMonths(fromMonth, toMonth), orgUnitId), page);
    }

    @GetMapping("/labor-cost/export")
    public ResponseEntity<byte[]> exportLaborCost(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromMonth,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toMonth,
            @RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.exportLaborCost(
                        new LaborCostFigures.Criteria(ReportPeriod.ofMonths(fromMonth, toMonth), orgUnitId))
                .toResponse();
    }

    /** Hiệu suất thiết bị theo trung tâm công việc. */
    @GetMapping("/equipment-efficiency")
    public EquipmentEfficiency equipmentEfficiency(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            PageQuery page) {
        return service.equipment(new EquipmentFigures.Criteria(ReportPeriod.of(from, to), orgUnitId), page);
    }

    @GetMapping("/equipment-efficiency/export")
    public ResponseEntity<byte[]> exportEquipmentEfficiency(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.exportEquipment(new EquipmentFigures.Criteria(ReportPeriod.of(from, to), orgUnitId))
                .toResponse();
    }

    /** Bảo trì theo thiết bị: giờ dừng, phiếu định kỳ có hạn trong kỳ, chi phí phụ tùng và dịch vụ. */
    @GetMapping("/maintenance")
    public MaintenanceReport maintenance(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            PageQuery page) {
        return maintenance.maintenance(ReportPeriod.of(from, to), orgUnitId, page);
    }

    @GetMapping("/maintenance/export")
    public ResponseEntity<byte[]> exportMaintenance(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID orgUnitId) {
        return maintenance.export(ReportPeriod.of(from, to), orgUnitId).toResponse();
    }
}
