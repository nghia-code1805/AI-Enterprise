package vn.mep.platform.internal.document;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.document.SeparationExceptionReport.Entry;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Báo cáo hậu kiểm duyệt bằng ngoại lệ tách nhiệm ({@code /api/separation-exceptions}, ADR 0022); chỉ đọc. */
@RestController
@Profile("api")
@RequestMapping("/api/separation-exceptions")
public class SeparationExceptionController {

    private final SeparationExceptionReport report;

    SeparationExceptionController(SeparationExceptionReport report) {
        this.report = report;
    }

    /** Lọc theo khoảng thời gian duyệt {@code [from, to)} (ISO-8601), loại chứng từ và người duyệt. */
    @GetMapping
    public PageResult<Entry> exceptions(
            @RequestParam(name = "from", required = false) @Nullable Instant from,
            @RequestParam(name = "to", required = false) @Nullable Instant to,
            @RequestParam(name = "documentType", required = false) @Nullable String documentType,
            @RequestParam(name = "approverId", required = false) @Nullable UUID approverId,
            @SortableBy(
                            value = {"approvedAt"},
                            defaultSort = "approvedAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(report.page(from, to, documentType, approverId, pageQuery.toPageable()));
    }
}
