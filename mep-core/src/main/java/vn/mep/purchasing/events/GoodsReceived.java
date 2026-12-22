package vn.mep.purchasing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Phiếu nhập kho theo đơn mua đã ghi sổ (thiết kế GĐ 2 mục 5.2, ADR 0048). Một record cho hai mã sự kiện, phân biệt bằng loại
 * sự kiện của outbox:
 * <ul>
 *   <li><b>PUR-GR</b> ({@link #EVENT_TYPE}): Nợ tài khoản của nhóm hạch toán ({@link #byGroup}) / Có 3388 theo nhà cung cấp
 *       ({@link #total}): hàng về trước, giá tạm theo đơn giá đơn mua, hóa đơn đóng 3388 sau;</li>
 *   <li><b>PUR-GR-REV</b> ({@link #EVENT_TYPE_REVERSAL}): phiếu đảo của phiếu nhập, cùng dòng nhưng đổi bên.</li>
 * </ul>
 * Chứng từ nguồn là phiếu kho ({@value #DOCUMENT_TYPE}): phiếu đã {@code POSTED} lúc duyệt nên bộ hạch toán không đặt trạng
 * thái. Số tiền (VND nguyên) ra JSON thành chuỗi; tên thành phần là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType    luôn là {@value #DOCUMENT_TYPE}
 * @param documentId      id phiếu nhập (hoặc phiếu đảo)
 * @param docNo           số phiếu
 * @param docDate         ngày phiếu = ngày hạch toán
 * @param orgUnitId       đơn vị của kho nhận = đơn vị của bút toán
 * @param supplierId      nhà cung cấp của đơn mua
 * @param purchaseOrderId đơn mua
 * @param warehouseId     kho nhận
 * @param byGroup         giá trị hàng nhập theo nhóm hạch toán
 * @param total           tổng giá trị (= tổng {@code byGroup}), bên 3388
 * @param reversal        đây là phiếu đảo
 * @param lines           các dòng nhập (để đối chiếu, bộ hạch toán không dùng)
 */
public record GoodsReceived(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID supplierId,
        UUID purchaseOrderId,
        UUID warehouseId,
        GroupAmounts byGroup,
        BigDecimal total,
        boolean reversal,
        List<Line> lines)
        implements PostableEvent {

    public GoodsReceived {
        lines = List.copyOf(lines);
    }

    /** Loại chứng từ nguồn: phiếu nhập kho. */
    public static final String DOCUMENT_TYPE = "STOCK_RECEIPT";

    /** PUR-GR: nhận hàng theo đơn mua. */
    public static final String EVENT_TYPE = "pur.GoodsReceived";

    public static final String EVENT_CODE = "PUR-GR";

    /** PUR-GR-REV: đảo phiếu nhập theo đơn mua. */
    public static final String EVENT_TYPE_REVERSAL = "pur.GoodsReceiptReversed";

    public static final String EVENT_CODE_REVERSAL = "PUR-GR-REV";

    /**
     * Một dòng nhập.
     *
     * @param stockMoveLineId     dòng phiếu kho
     * @param purchaseOrderLineId dòng đơn mua
     * @param itemId              mặt hàng
     * @param baseQuantity        số lượng nhập theo đơn vị cơ sở
     * @param amount              giá tạm (VND)
     */
    public record Line(
            UUID stockMoveLineId, UUID purchaseOrderLineId, UUID itemId, BigDecimal baseQuantity, BigDecimal amount) {}
}
