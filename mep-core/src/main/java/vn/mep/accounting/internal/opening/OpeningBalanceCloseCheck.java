package vn.mep.accounting.internal.opening;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/** Chặn khóa kỳ chứa ngày chuyển đổi khi chứng từ số dư đầu kỳ còn chưa ghi sổ (như phiếu kế toán, ADR 0032 và 0045). */
@Component
class OpeningBalanceCloseCheck implements PeriodCloseCheck {

    private final OpeningBalanceRepository documents;

    OpeningBalanceCloseCheck(OpeningBalanceRepository documents) {
        this.documents = documents;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        return documents.countUnpostedBetween(from, to, DocumentStatus.POSTED) == 0
                ? Optional.empty()
                : Optional.of("chứng từ số dư đầu kỳ chưa ghi sổ");
    }
}
