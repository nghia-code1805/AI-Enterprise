package vn.mep.accounting.internal.closing;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.hr.HrApi;

/**
 * Chặn khóa kỳ khi còn bảng lương hoặc phiếu đảo bảng lương chưa duyệt đủ cấp có ngày trong kỳ (thiết kế GĐ 4 mục 7.4). Bảng lương đã duyệt mà chưa vào sổ
 * thì sự kiện của nó đã chặn ở phép kiểm của bộ hạch toán.
 */
@Component
class PayrollCloseCheck implements PeriodCloseCheck {

    private final HrApi hr;

    PayrollCloseCheck(HrApi hr) {
        this.hr = hr;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        long count = hr.unapprovedPayrolls(from, to);
        return count == 0 ? Optional.empty() : Optional.of("còn " + count + " bảng lương chưa duyệt xong");
    }
}
