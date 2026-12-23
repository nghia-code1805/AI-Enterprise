package vn.mep.sales;

/**
 * API công khai của module <b>Bán hàng</b>: module khác chỉ được dùng interface này, cổng {@link ReceivableExposure} (để cài,
 * ADR 0047) và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Chưa có phương thức; thêm dần khi làm GĐ 2. Dự kiến cung cấp:
 * <ul>
 *   <li>đơn bán còn mở và số lượng chưa giao (đầu vào MPS/MRP);</li>
 *   <li>trạng thái hóa đơn và hóa đơn điện tử.</li>
 * </ul>
 */
public interface SalesApi {}
