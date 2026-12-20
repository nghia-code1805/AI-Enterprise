package vn.mep.accounting.internal.allocation;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/** Chặn khóa kỳ khi còn chứng từ ghi nhận chi phí chờ phân bổ chưa ghi sổ có ngày trong kỳ (như phiếu kế toán, ADR 0032). */
@Component
class DeferredExpenseRecognitionCloseCheck implements PeriodCloseCheck {

    private final DeferredExpenseRecognitionRepository recognitions;

    DeferredExpenseRecognitionCloseCheck(DeferredExpenseRecognitionRepository recognitions) {
        this.recognitions = recognitions;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        long count = recognitions.countUnpostedBetween(from, to, DocumentStatus.POSTED);
        return count == 0
                ? Optional.empty()
                : Optional.of("còn " + count + " chứng từ ghi nhận chi phí chờ phân bổ chưa ghi sổ");
    }
}
