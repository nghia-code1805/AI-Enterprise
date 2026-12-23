/**
 * Sự kiện công khai của module <b>Kế hoạch &amp; Sản xuất</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: MFG-ISS, MFG-RET, MFG-RCV, MFG-RCV-REV, MFG-SCR, MFG-SCR-REV, cùng record
 * {@link vn.mep.manufacturing.events.ProductionStockMoved}. Bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.manufacturing.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
