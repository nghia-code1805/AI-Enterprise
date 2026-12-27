package vn.mep.accounting.internal.profit;

import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/** Chặn khóa tháng 1 khi lợi nhuận năm trước chưa chuyển hết sang 4211, hoặc còn chứng từ chuyển chưa ghi sổ (ADR 0071). */
@Component
class ProfitTransferCloseCheck implements PeriodCloseCheck {

    private final ProfitTransferRepository transfers;
    private final RetainedProfitReader ledger;

    ProfitTransferCloseCheck(ProfitTransferRepository transfers, RetainedProfitReader ledger) {
        this.transfers = transfers;
        this.ledger = ledger;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        if (from.getMonth() != Month.JANUARY) {
            return Optional.empty();
        }
        int year = from.getYear();
        List<String> pending = new ArrayList<>();
        long count = transfers.countByFiscalYearAndStatusNot(year, DocumentStatus.POSTED);
        if (count > 0) {
            pending.add("còn " + count + " chứng từ chuyển lợi nhuận đầu năm chưa ghi sổ");
        }
        List<ProfitTransferLine.Content> left = ledger.outstanding(year);
        if (!left.isEmpty()) {
            pending.add(left.stream()
                    .map(line -> (line.amount().signum() < 0 ? "lãi " : "lỗ ")
                            + line.amount().abs().toPlainString() + " đồng ở tài khoản " + line.accountCode())
                    .collect(Collectors.joining(
                            ", ", "lợi nhuận tới hết năm " + (year - 1) + " chưa chuyển sang 4211: ", "")));
        }
        return pending.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", pending));
    }
}
