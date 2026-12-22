package vn.mep.inventory;

import java.util.List;
import java.util.UUID;

/**
 * Cổng của chứng từ nguồn phiếu kho (ADR 0046 mục 2): {@code inventory} khai, module nguồn cài (đơn mua của
 * {@code purchasing}, đơn bán của {@code sales}), mỗi loại nguồn đúng một bean: hai bean cùng loại thì lõi không khởi động,
 * loại chưa có bean thì lập phiếu từ nó bị từ chối {@code 422 MEP-INV-SOURCE-UNAVAILABLE}. {@code inventory} không đọc bảng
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

    /** Gợi ý phiếu: kho và phần còn lại của các dòng; chứng từ nguồn không dùng được thì ném lỗi. */
    SourceDraft draft(UUID sourceDocId);

    /** Kiểm phiếu lúc trình và mỗi lần duyệt: số lượng không vượt phần còn lại, mặt hàng và kho khớp, tách nhiệm. */
    void check(StockMoveView move, CheckPhase phase);

    /** Phiếu vừa ghi sổ: nguồn khóa chứng từ của mình, cộng số đã nhận hoặc đã giao, rồi phát sự kiện hạch toán. */
    void posted(StockMoveView move, List<PostedLine> lines);

    /** Phiếu đảo vừa ghi sổ: nguồn trừ số đã nhận hoặc đã giao và phát sự kiện đảo. */
    void reversed(StockMoveView reversal, List<PostedLine> lines);
}
