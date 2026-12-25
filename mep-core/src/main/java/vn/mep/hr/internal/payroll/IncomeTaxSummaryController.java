package vn.mep.hr.internal.payroll;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.hr.internal.payroll.IncomeTaxSummaries.IncomeTaxSummaryView;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Tổng hợp thuế TNCN cả năm ({@code /api/income-tax-summaries}); quyền kiểm ở {@link IncomeTaxSummaries}. */
@RestController
@Profile("api")
@RequestMapping("/api/income-tax-summaries")
public class IncomeTaxSummaryController {

    private static final int MIN_YEAR = 2000;
    private static final int MAX_YEAR = 2999;

    private final IncomeTaxSummaries summaries;

    IncomeTaxSummaryController(IncomeTaxSummaries summaries) {
        this.summaries = summaries;
    }

    @GetMapping
    public PageResult<IncomeTaxSummaryView> list(
            @RequestParam int year,
            @SortableBy(value = "employeeCode", defaultSort = "employeeCode,asc") PageQuery pageQuery) {
        return summaries.page(checked(year), pageQuery);
    }

    /** Bảng kê Excel của cả năm. */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam int year) {
        return PayrollFiles.attachment(
                IncomeTaxSummaryXlsxWriter.write(year, summaries.export(checked(year))),
                PayrollXlsxWriter.CONTENT_TYPE,
                "tong-hop-thue-" + year + ".xlsx");
    }

    private static int checked(int year) {
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION, "Năm phải từ " + MIN_YEAR + " đến " + MAX_YEAR + ".");
        }
        return year;
    }
}
