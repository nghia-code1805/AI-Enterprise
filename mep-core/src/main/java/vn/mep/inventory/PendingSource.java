package vn.mep.inventory;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Chứng từ nguồn còn hàng chờ nhập hoặc chờ xuất ({@link StockMoveSource#pending}). Không có giá: người xem là thủ kho.
 *
 * @param docId       id chứng từ nguồn
 * @param docNo       số chứng từ
 * @param warehouseId kho nhập hoặc xuất
 * @param partnerType loại đối tác; trống nếu không có
 * @param partnerId   đối tác
 * @param dueOn       ngày hẹn sớm nhất của phần còn lại; trống khi chứng từ không nêu
 * @param openLines   số dòng còn chờ
 */
public record PendingSource(
        UUID docId,
        String docNo,
        UUID warehouseId,
        @Nullable StockPartnerType partnerType,
        @Nullable UUID partnerId,
        @Nullable LocalDate dueOn,
        int openLines) {

    public PendingSource {
        Objects.requireNonNull(docId, "docId");
        Objects.requireNonNull(docNo, "docNo");
        Objects.requireNonNull(warehouseId, "warehouseId");
    }
}
