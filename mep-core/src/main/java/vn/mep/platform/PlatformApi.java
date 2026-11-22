package vn.mep.platform;

/**
 * API công khai của module <b>Nền tảng</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Chưa có phương thức; thêm dần khi làm GĐ 0. Dự kiến cung cấp:
 * <ul>
 *   <li>tenant và đơn vị (pháp nhân, chi nhánh) của phiên hiện tại;</li>
 *   <li>kiểm tra quyền và phạm vi dữ liệu;</li>
 *   <li>cấp số chứng từ khi duyệt (theo tenant + loại + năm);</li>
 *   <li>khởi động và tra cứu luồng phê duyệt;</li>
 *   <li>tra tham số pháp lý theo ngày hiệu lực;</li>
 *   <li>ghi sự kiện vào {@code plt.outbox_event} trong cùng transaction với chứng từ.</li>
 * </ul>
 */
public interface PlatformApi {
}
