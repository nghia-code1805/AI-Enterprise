package vn.mep.accounting;

/**
 * API công khai của module <b>Kế toán</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Chưa có phương thức; thêm dần khi làm GĐ 1. Dự kiến cung cấp:
 * <ul>
 *   <li>hệ thống tài khoản (cho cấu hình và giao diện);</li>
 *   <li>trạng thái kỳ kế toán (còn mở hay đã khóa).</li>
 * </ul>
 * <p>
 * <b>Lưu ý:</b> Accounting phụ thuộc {@code events} của sales, purchasing, inventory, manufacturing, hr, finance. Các module đó KHÔNG được gọi interface này (sẽ tạo vòng phụ thuộc, ModularityTests báo lỗi); cách xử lý xem CLAUDE.md, mục "Bẫy đã biết".
 */
public interface AccountingApi {
}
