/**
 * Sự kiện công khai của module <b>Kho</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: INV-OH ({@code OverheadMaterialIssued}), INV-ADJ ({@code StockCountAdjusted}).
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 2; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.inventory.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
