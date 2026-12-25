package vn.mep.reporting.internal.sales;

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

/** Báo cáo doanh thu và lãi gộp ({@code /api/reports/sales}); quyền kiểm ở {@link SalesReportService}, tệp xuất đồng bộ. */
@RestController
@Profile("api")
@RequestMapping("/api/reports/sales")
public class SalesReportController {

    private final SalesReportService service;

    SalesReportController(SalesReportService service) {
        this.service = service;
    }

    /** Doanh thu, giá vốn, lãi gộp từ {@code from} đến {@code to} (bao gồm hai đầu, tối đa 24 tháng). */
    @GetMapping
    public SalesReport report(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam SalesGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID itemId,
            PageQuery page) {
        return service.report(criteria(from, to, groupBy, orgUnitId, customerId, itemId), page);
    }

    /** Bản Excel của mọi nhóm, cùng điều kiện. */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam SalesGrouping groupBy,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID itemId) {
        return service.export(criteria(from, to, groupBy, orgUnitId, customerId, itemId))
                .toResponse();
    }

    /** Đối chiếu với 511, 521, 632 trên sổ cái; cần quyền xem trên cả doanh nghiệp. */
    @GetMapping("/reconciliation")
    public SalesReconciliation reconcile(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.reconcile(ReportPeriod.of(from, to));
    }

    private static SalesFigures.Criteria criteria(
            LocalDate from,
            LocalDate to,
            SalesGrouping groupBy,
            @Nullable UUID orgUnitId,
            @Nullable UUID customerId,
            @Nullable UUID itemId) {
        return new SalesFigures.Criteria(ReportPeriod.of(from, to), groupBy, orgUnitId, customerId, itemId);
    }
}
