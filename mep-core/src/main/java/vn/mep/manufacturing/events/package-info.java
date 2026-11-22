/**
 * Sự kiện công khai của module <b>Kế hoạch &amp; Sản xuất</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: MFG-ISS ({@code MaterialIssued}), MFG-RCV ({@code FinishedGoodsReceived}).
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 3; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.manufacturing.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
