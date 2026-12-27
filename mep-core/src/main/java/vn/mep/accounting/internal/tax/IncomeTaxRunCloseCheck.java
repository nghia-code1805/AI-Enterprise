package vn.mep.accounting.internal.tax;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/** Chặn khóa kỳ khi còn chứng từ thuế thu nhập doanh nghiệp chưa ghi sổ có ngày trong kỳ (ADR 0071). Quên lập thì chỉ B02 cảnh báo. */
@Component
class IncomeTaxRunCloseCheck implements PeriodCloseCheck {

    private final IncomeTaxRunRepository runs;

    IncomeTaxRunCloseCheck(IncomeTaxRunRepository runs) {
        this.runs = runs;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        long count = runs.countByDocDateBetweenAndStatusNot(from, to, DocumentStatus.POSTED);
        return count == 0
                ? Optional.empty()
                : Optional.of("còn " + count + " chứng từ thuế thu nhập doanh nghiệp chưa ghi sổ");
    }
}
