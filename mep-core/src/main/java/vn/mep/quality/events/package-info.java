/**
 * Sự kiện công khai của module <b>Chất lượng</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Chưa có sự kiện nào: phiếu kiểm tra và NCR không sinh bút toán, không module nào cần biết (ADR 0055).
 */
@NamedInterface("events")
@NullMarked
package vn.mep.quality.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
