package vn.mep.platform.internal.iam;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.iam.DutyExceptionReport.DutyExceptionEntry;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Báo cáo hậu kiểm ngoại lệ tách nhiệm lúc giao vai trò ({@code /api/duty-exceptions}, ADR 0020); chỉ đọc. */
@RestController
@Profile("api")
@RequestMapping("/api/duty-exceptions")
public class DutyExceptionController {

    private final DutyExceptionReport report;

    DutyExceptionController(DutyExceptionReport report) {
        this.report = report;
    }

    /** Lọc theo khoảng thời gian xác nhận {@code [from, to)} (ISO-8601) và người được giao vai trò. */
    @GetMapping
    public PageResult<DutyExceptionEntry> dutyExceptions(
            @RequestParam(name = "from", required = false) @Nullable Instant from,
            @RequestParam(name = "to", required = false) @Nullable Instant to,
            @RequestParam(name = "userId", required = false) @Nullable UUID userId,
            @SortableBy(
                            value = {"approvedAt"},
                            defaultSort = "approvedAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(report.page(from, to, userId, pageQuery.toPageable()));
    }
}
