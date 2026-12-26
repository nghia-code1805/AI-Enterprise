package vn.mep.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Phiếu kho như chứng từ nguồn thấy ({@link StockMoveSource}): đầu phiếu và các dòng, số lượng theo đơn vị của dòng và theo
 * đơn vị cơ sở.
 *
 * @param id             id phiếu kho
 * @param documentType   loại chứng từ ({@code STOCK_RECEIPT}, {@code STOCK_ISSUE})
 * @param docNo          số phiếu; trống khi chưa duyệt
 * @param docDate        ngày phiếu
 * @param moveType       loại nghiệp vụ
 * @param warehouseId    kho nhập hoặc kho xuất
 * @param sourceDocType  loại chứng từ nguồn
 * @param sourceDocId    id chứng từ nguồn
 * @param reversalOfId   phiếu gốc, khi đây là phiếu đảo
 * @param createdBy      người lập phiếu
 * @param sourceException phiếu đã được trình như ngoại lệ ({@link StockMoveSource#needsException}); lúc trình luôn là {@code false}
 * @param lines          các dòng theo số dòng
 */
public record StockMoveView(
        UUID id,
        String documentType,
        @Nullable String docNo,
        LocalDate docDate,
        MoveType moveType,
        UUID warehouseId,
        String sourceDocType,
        UUID sourceDocId,
        @Nullable UUID reversalOfId,
        UUID createdBy,
        boolean sourceException,
        List<Line> lines) {

    public StockMoveView {
        Objects.requireNonNull(id, "id");
        lines = List.copyOf(lines);
    }

    /**
     * Một dòng.
     *
     * @param lineId       id dòng phiếu kho
     * @param lineNo       số dòng
     * @param sourceLineId dòng của chứng từ nguồn
     * @param itemId       mặt hàng
     * @param uomId        đơn vị của dòng
     * @param quantity     số lượng theo đơn vị của dòng
     * @param baseQuantity số lượng theo đơn vị cơ sở
     * @param rejectedQuantity số không đạt theo đơn vị của dòng; 0 khi không có
     * @param rejectedBaseQuantity số không đạt kiểm tra đầu vào theo đơn vị cơ sở (dòng nhập mua; 0 khi không có): không vào
     *     kho, nguồn trừ vào phần còn lại
     * @param lotId        lô hoặc serial; trống khi mặt hàng không theo dõi lô
     */
    public record Line(
            UUID lineId,
            int lineNo,
            UUID sourceLineId,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal rejectedQuantity,
            BigDecimal rejectedBaseQuantity,
            @Nullable UUID lotId) {}
}
