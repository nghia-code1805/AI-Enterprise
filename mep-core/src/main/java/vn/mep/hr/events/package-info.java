/**
 * Sự kiện công khai của module <b>Nhân sự – Tiền lương</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: HR-PAY và HR-INS (cùng sinh từ {@code PayrollApproved}).
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 4; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.hr.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
