package vn.mep.inventory;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Cổng của chứng từ nguồn phiếu kho (ADR 0046 mục 2): {@code inventory} khai, module nguồn cài (đơn mua của
 * {@code purchasing}, đơn bán của {@code sales}, lệnh sản xuất của {@code manufacturing}), mỗi cặp (loại nguồn, loại phiếu) đúng
 * một bean (ADR 0051): hai bean cùng cặp thì lõi không khởi động, loại chưa có bean thì lập phiếu từ nó bị từ chối {@code 422 MEP-INV-SOURCE-UNAVAILABLE}. {@code inventory} không đọc bảng
 * của nguồn và không gọi ngược module nguồn bằng cách nào khác.
 * <p>
 * Mọi hàm chạy trong transaction của phiếu kho (của {@code inventory}) và ném {@code BusinessException} khi từ chối; ngoại lệ
 * hủy cả thao tác trên phiếu. Tách nhiệm theo chứng từ nguồn (người duyệt phiếu nhập không phải người lập đơn mua, mục 10.3)
 * nằm trong {@link #check} và dựa trên người dùng của request.
 */
public interface StockMoveSource {

    /** Loại chứng từ nguồn, khớp {@code DocumentEntity.documentType()} của nó ({@code PURCHASE_ORDER}…). */
    String sourceDocType();

    /** Loại phiếu kho lập từ nguồn này (nhập mua, xuất bán…); quyết định hướng phiếu. */
    MoveType moveType();

    /** Loại phiếu mặc định khi người lập không nêu mà chứng từ nguồn có nhiều loại; mỗi loại nguồn tối đa một bean trả {@code true}. */
    default boolean isDefault() {
        return false;
    }

    /** Gợi ý phiếu: kho và phần còn lại của các dòng; chứng từ nguồn không dùng được thì ném lỗi. */
    SourceDraft draft(UUID sourceDocId);

    /**
     * Các chứng từ đang chờ lập phiếu loại này ở một trong các kho, hẹn sớm nhất trước, chứng từ không hẹn ngày sau cùng: danh sách "Việc
     * của kho". Trống là nguồn chưa khai. Chạy trong transaction chỉ đọc.
     *
     * @param warehouseIds không rỗng
     */
    default List<PendingSource> pending(Collection<UUID> warehouseIds, int limit) {
        return List.of();
    }

    /** Kiểm phiếu lúc trình và mỗi lần duyệt: số lượng không vượt phần còn lại, mặt hàng và kho khớp, tách nhiệm. */
    void check(StockMoveView move, CheckPhase phase);

    /**
     * Phiếu có là ngoại lệ phải đi luồng duyệt riêng không (xuất vượt định mức của lệnh sản xuất, ADR 0051). Kho hỏi lúc trình, sau
     * {@link #check}, và lưu câu trả lời trên phiếu ({@link StockMoveView#sourceException}); chỉ có nghĩa với phiếu xuất. Phiếu thường
     * thành ngoại lệ trước khi duyệt xong thì {@link #check} từ chối.
     */
    default boolean needsException(StockMoveView move) {
        return false;
    }

    /**
     * Giá trị nhập (VND) theo id dòng phiếu, tính lại ngay trước khi ghi sổ tồn, thay cho giá trị gợi ý lúc lưu phiếu. Dùng khi giá phụ
     * thuộc các phiếu khác vừa ghi sổ (trả nguyên vật liệu, giá tạm tính của sản phẩm). Dòng không có mặt giữ giá trị đã lưu. Gọi sau
     * {@link #check} của lần duyệt cấp cuối nên khóa của chứng từ nguồn đang được giữ; không gọi với phiếu đảo.
     */
    default Map<UUID, BigDecimal> receiptAmounts(StockMoveView move) {
        return Map.of();
    }

    /** Phiếu vừa ghi sổ: nguồn khóa chứng từ của mình, cộng số đã nhận hoặc đã giao, rồi phát sự kiện hạch toán. */
    void posted(StockMoveView move, List<PostedLine> lines);

    /** Phiếu đảo vừa ghi sổ: nguồn trừ số đã nhận hoặc đã giao và phát sự kiện đảo. */
    void reversed(StockMoveView reversal, List<PostedLine> lines);
}
