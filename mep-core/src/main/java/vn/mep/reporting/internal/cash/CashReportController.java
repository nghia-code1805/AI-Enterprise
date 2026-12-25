package vn.mep.reporting.internal.cash;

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

/** Báo cáo dòng tiền; quyền kiểm ở {@link CashReportService}, tệp xuất đồng bộ. */
@RestController
@Profile("api")
@RequestMapping("/api/reports")
public class CashReportController {

    private final CashReportService service;

    CashReportController(CashReportService service) {
        this.service = service;
    }

    /** Dòng tiền từ {@code from} đến {@code to} (bao gồm hai đầu, tối đa 24 tháng). */
    @GetMapping("/cash-flow")
    public CashFlowReport cashFlow(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam CashFlowGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            PageQuery page) {
        return service.flow(new CashFlowFigures.Criteria(ReportPeriod.of(from, to), groupBy, orgUnitId), page);
    }

    @GetMapping("/cash-flow/export")
    public ResponseEntity<byte[]> exportCashFlow(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam CashFlowGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.exportFlow(new CashFlowFigures.Criteria(ReportPeriod.of(from, to), groupBy, orgUnitId))
                .toResponse();
    }

    /** Dự kiến thu, chi tính từ hôm nay. */
    @GetMapping("/cash-forecast")
    public CashForecast cashForecast(@RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.forecast(orgUnitId);
    }

    @GetMapping("/cash-forecast/export")
    public ResponseEntity<byte[]> exportCashForecast(@RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.exportForecast(orgUnitId).toResponse();
    }
}
