/**
 * Sự kiện công khai của module <b>Kho</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: INV-TRF, INV-CSG-OUT, INV-CSG-IN ({@link vn.mep.inventory.events.StockTransferred}, GĐ 2 lát 1; số tiền
 * theo nhóm hạch toán ở {@link vn.mep.inventory.events.GroupAmounts}); INV-OH ({@code OverheadMaterialIssued}), INV-ADJ
 * ({@code StockCountAdjusted}) làm ở lát 5.
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 2; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.inventory.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
