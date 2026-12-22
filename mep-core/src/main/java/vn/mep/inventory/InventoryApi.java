package vn.mep.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * API công khai của module <b>Kho</b>: module khác chỉ được dùng interface này, các kiểu ở gói gốc và gói {@code events},
 * không chạm vào {@code internal}. Tồn chỉ đổi qua phiếu kho ({@code inv.stock_move}, nguyên tắc 3); chứng từ nguồn của phiếu
 * kho cài {@link StockMoveSource}.
 * <p>
 * Các hàm giữ hàng chạy trong transaction của người gọi (bắt buộc có) và không kiểm quyền: service của người gọi đã kiểm.
 * Số lượng là đơn vị cơ sở của mặt hàng.
 */
public interface InventoryApi {

    /** Số có thể bán = tồn − đang giữ của mặt hàng ở kho; không khóa (để hiển thị). Chưa có tồn thì 0. */
    BigDecimal atp(UUID itemId, UUID warehouseId);

    /**
     * Giữ hàng cho các dòng của chứng từ nguồn: khóa dòng tồn theo thứ tự (mặt hàng, kho), mỗi dòng giữ phần nhỏ hơn giữa số
     * xin và số có thể bán (GĐ 2 D-5). Gọi lại với cùng dòng thì đặt lại phần đang giữ của dòng đó, không cộng thêm.
     *
     * @return số đang giữ của từng dòng sau lần gọi, theo thứ tự {@code lines}
     */
    List<Reserved> reserve(String sourceDocType, UUID sourceDocId, List<ReserveLine> lines);

    /** Nhả mọi phần còn giữ của chứng từ nguồn (đóng hoặc hủy đơn). Không có gì đang giữ thì không làm gì. */
    void releaseReservation(String sourceDocType, UUID sourceDocId);

    /**
     * Một dòng xin giữ hàng.
     *
     * @param sourceLineId dòng của chứng từ nguồn (khóa của phần giữ)
     * @param itemId       mặt hàng
     * @param warehouseId  kho
     * @param quantity     số xin giữ (đơn vị cơ sở, lớn hơn hoặc bằng 0)
     */
    record ReserveLine(UUID sourceLineId, UUID itemId, UUID warehouseId, BigDecimal quantity) {

        public ReserveLine {
            Objects.requireNonNull(sourceLineId, "sourceLineId");
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    /** Số đang giữ của một dòng nguồn. */
    record Reserved(UUID sourceLineId, BigDecimal quantity) {}
}
