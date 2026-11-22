/**
 * Sự kiện công khai của module <b>Dữ liệu chủ</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện thay đổi dữ liệu chủ (ví dụ mặt hàng, khách hàng được duyệt).
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 0; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
package vn.mep.masterdata.events;

import org.springframework.modulith.NamedInterface;
