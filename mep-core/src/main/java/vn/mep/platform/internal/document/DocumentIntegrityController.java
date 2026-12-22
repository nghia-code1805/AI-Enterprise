package vn.mep.platform.internal.document;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.document.DocumentIntegrityReport.DocumentIntegrityIssue;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Chứng từ đã ghi sổ bị sửa ngầm ({@code /api/document-integrity-issues}, ADR 0044); chỉ đọc. */
@RestController
@Profile("api")
@RequestMapping("/api/document-integrity-issues")
public class DocumentIntegrityController {

    private final DocumentIntegrityReport report;

    DocumentIntegrityController(DocumentIntegrityReport report) {
        this.report = report;
    }

    /** Lọc theo loại chứng từ ({@code documentType}, ví dụ {@code JOURNAL_VOUCHER}). */
    @GetMapping
    public PageResult<DocumentIntegrityIssue> issues(
            @RequestParam(name = "documentType", required = false) @Nullable String documentType,
            @SortableBy(
                            value = {"detectedAt"},
                            defaultSort = "detectedAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(report.page(documentType, pageQuery.toPageable()));
    }
}
