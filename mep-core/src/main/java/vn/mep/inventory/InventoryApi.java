package vn.mep.inventory;

/**
 * API công khai của module <b>Kho</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Chưa có phương thức; thêm dần khi làm GĐ 2. Dự kiến cung cấp:
 * <ul>
 *   <li>ghi phiếu kho cho mua, bán, sản xuất, kiểm kê (đường duy nhất làm đổi tồn);</li>
 *   <li>tồn khả dụng và ATP; giữ hàng bằng khóa dòng trong transaction;</li>
 *   <li>đơn giá xuất kho theo phương pháp cấu hình.</li>
 * </ul>
 */
public interface InventoryApi {
}
