/**
 * Sự kiện công khai của module <b>Nhân sự – Tiền lương</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán của bảng lương: {@code PayrollApproved} (HR-PAY, HR-PAY-REV) và {@code PayrollContributionsAccrued} (HR-INS, HR-INS-REV),
 * cùng phát khi bảng lương được duyệt đủ cấp. Bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.hr.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
