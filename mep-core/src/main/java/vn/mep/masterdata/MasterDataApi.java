package vn.mep.masterdata;

/**
 * API công khai của module <b>Dữ liệu chủ</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Chưa có phương thức; thêm dần khi làm GĐ 0. Dự kiến cung cấp:
 * <ul>
 *   <li>tra cứu tổ chức, khách hàng, nhà cung cấp, mặt hàng, kho và vị trí;</li>
 *   <li>nhóm hạch toán của mặt hàng (để chọn TK 152/153/155/156);</li>
 *   <li>quy đổi đơn vị tính;</li>
 *   <li>cặp khách hàng – nhà cung cấp đã liên kết (bù trừ công nợ).</li>
 * </ul>
 */
public interface MasterDataApi {
}
