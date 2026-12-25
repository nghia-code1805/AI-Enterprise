package vn.mep.reporting.internal.overview;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Trang tổng quan; quyền kiểm ở {@link ReportOverviewService}. */
@RestController
@Profile("api")
@RequestMapping("/api/reports/overview")
public class ReportOverviewController {

    private final ReportOverviewService service;

    ReportOverviewController(ReportOverviewService service) {
        this.service = service;
    }

    /** Các số của hôm nay và tháng này; nhóm nào người xem không có quyền thì trống. */
    @GetMapping
    public ReportOverview overview(@RequestParam(required = false) @Nullable UUID orgUnitId) {
        return service.overview(orgUnitId);
    }
}
