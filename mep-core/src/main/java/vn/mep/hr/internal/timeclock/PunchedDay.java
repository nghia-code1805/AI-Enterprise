package vn.mep.hr.internal.timeclock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.timeclock.PunchFinding.PunchIssue;

/**
 * Công của một người trong một ngày, suy ra từ lượt quẹt.
 *
 * @param shiftId         ca của ngày; trống khi người đó không có ca
 * @param firstPunch      lượt đầu còn hiệu lực
 * @param lastPunch       lượt cuối còn hiệu lực
 * @param manualPunches   số lượt do người nhập tay
 * @param workHours       giờ thường đề xuất; 0 khi ngày không chắc
 * @param extraDayHours   giờ ngoài chuẩn ban ngày: chỉ vào bảng công khi người lập xác nhận
 * @param extraNightHours giờ ngoài chuẩn ban đêm
 */
public record PunchedDay(
        UUID employeeId,
        LocalDate workDate,
        @Nullable UUID shiftId,
        @Nullable Instant firstPunch,
        @Nullable Instant lastPunch,
        int manualPunches,
        BigDecimal workHours,
        BigDecimal nightHours,
        BigDecimal extraDayHours,
        BigDecimal extraNightHours,
        List<PunchFinding> findings) {

    public boolean has(PunchIssue issue) {
        return findings.stream().anyMatch(finding -> finding.issue() == issue);
    }
}
