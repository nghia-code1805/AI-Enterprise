/**
 * Sự kiện công khai của module <b>Kế toán</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện nội bộ của kế toán (ví dụ kỳ đã khóa). Các bút toán ACC-DEP, ACC-ALLOC, ACC-VAT, ACC-FX, ACC-NET, ACC-CLOSE, MFG-CLOSE do chính accounting sinh.
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 1; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.accounting.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
