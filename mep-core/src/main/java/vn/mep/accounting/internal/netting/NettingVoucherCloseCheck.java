package vn.mep.accounting.internal.netting;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/** Chặn khóa kỳ khi còn chứng từ bù trừ chưa ghi sổ (nháp, chờ duyệt) có ngày trong kỳ (như phiếu kế toán, ADR 0032). */
@Component
class NettingVoucherCloseCheck implements PeriodCloseCheck {

    private final NettingVoucherRepository vouchers;

    NettingVoucherCloseCheck(NettingVoucherRepository vouchers) {
        this.vouchers = vouchers;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        long count = vouchers.countUnpostedBetween(from, to, DocumentStatus.POSTED);
        return count == 0 ? Optional.empty() : Optional.of("còn " + count + " chứng từ bù trừ chưa ghi sổ");
    }
}
