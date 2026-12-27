package vn.mep.accounting.internal.disposal;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/** Chặn khóa kỳ khi còn chứng từ ghi giảm chưa ghi sổ có ngày trong kỳ. */
@Component
class AssetDisposalCloseCheck implements PeriodCloseCheck {

    private final AssetDisposalRepository disposals;

    AssetDisposalCloseCheck(AssetDisposalRepository disposals) {
        this.disposals = disposals;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        long count = disposals.countUnpostedBetween(from, to, DocumentStatus.POSTED);
        return count == 0
                ? Optional.empty()
                : Optional.of("còn " + count + " chứng từ ghi giảm tài sản, chi phí chờ phân bổ chưa ghi sổ");
    }
}
