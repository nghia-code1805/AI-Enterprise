package vn.mep.reporting;

/**
 * API công khai của module <b>Báo cáo &amp; phân tích</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Chưa có phương thức; thêm dần khi làm GĐ 5. Dự kiến cung cấp:
 * <ul>
 *   <li>số liệu dashboard và báo cáo trong ngày (đọc bản sao, cache 15 giây).</li>
 * </ul>
 * <p>
 * <b>Lưu ý:</b> Module nghiệp vụ không phụ thuộc reporting; interface này phục vụ lớp web của chính reporting.
 */
public interface ReportingApi {
}
