package vn.mep.accounting.internal.vat;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/** Chặn khóa kỳ khi còn chứng từ khấu trừ thuế GTGT chưa ghi sổ có ngày trong kỳ (như phiếu kế toán, ADR 0032). */
@Component
class VatDeductionRunCloseCheck implements PeriodCloseCheck {

    private final VatDeductionRunRepository runs;

    VatDeductionRunCloseCheck(VatDeductionRunRepository runs) {
        this.runs = runs;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        long count = runs.countUnpostedBetween(from, to, DocumentStatus.POSTED);
        return count == 0 ? Optional.empty() : Optional.of("còn " + count + " chứng từ khấu trừ thuế GTGT chưa ghi sổ");
    }
}
