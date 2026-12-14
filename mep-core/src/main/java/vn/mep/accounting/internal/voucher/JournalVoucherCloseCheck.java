package vn.mep.accounting.internal.voucher;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Chặn khóa kỳ khi còn phiếu kế toán chưa ghi sổ (nháp, chờ duyệt) có ngày trong kỳ (ADR 0032): người lập ghi sổ, đổi ngày
 * hoặc xóa phiếu nháp trước khi khóa.
 */
@Component
class JournalVoucherCloseCheck implements PeriodCloseCheck {

    private final JournalVoucherRepository vouchers;

    JournalVoucherCloseCheck(JournalVoucherRepository vouchers) {
        this.vouchers = vouchers;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        long count = vouchers.countUnpostedBetween(from, to, DocumentStatus.POSTED);
        return count == 0 ? Optional.empty() : Optional.of("còn " + count + " phiếu kế toán chưa ghi sổ");
    }
}
