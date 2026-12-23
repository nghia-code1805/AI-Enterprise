package vn.mep.platform.internal.integration;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.integration.IntegrationJobReport.IntegrationJobView;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Theo dõi việc gửi sang hệ thống ngoài ({@code /api/integration-jobs}); quyền kiểm ở {@link IntegrationJobReport}. */
@RestController
@Profile("api")
@RequestMapping("/api/integration-jobs")
public class IntegrationJobController {

    private final IntegrationJobReport report;

    IntegrationJobController(IntegrationJobReport report) {
        this.report = report;
    }

    @GetMapping
    public PageResult<IntegrationJobView> list(
            @RequestParam(required = false) @Nullable IntegrationJobStatus status,
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(report.page(status, pageQuery.toPageable()));
    }
}
