package vn.mep.sales.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Phiếu xuất kho theo đơn bán đã ghi sổ (thiết kế GĐ 2 mục 6.4, ADR 0048: giá vốn ghi lúc giao). Một record cho hai mã sự kiện,
 * phân biệt bằng loại sự kiện của outbox:
 * <ul>
 *   <li><b>SAL-DLV</b> ({@link #EVENT_TYPE}): Nợ 632 ({@link #totalCost}) / Có tài khoản của nhóm hạch toán ({@link #byGroup},
 *       hàng xuất từ kho thường) và Có 157 ({@link #consignmentAmount}, hàng xuất từ kho hàng gửi bán);</li>
 *   <li><b>SAL-DLV-REV</b> ({@link #EVENT_TYPE_REVERSAL}): phiếu đảo của phiếu xuất, cùng dòng nhưng đổi bên.</li>
 * </ul>
 * Chứng từ nguồn là phiếu kho ({@code STOCK_ISSUE}): phiếu đã {@code POSTED} lúc duyệt nên bộ hạch toán không đặt trạng thái.
 * Số tiền (VND nguyên) ra JSON thành chuỗi; tên thành phần là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType      loại phiếu kho (phiếu xuất, phiếu đảo cùng loại)
 * @param documentId        id phiếu xuất (hoặc phiếu đảo)
 * @param docNo             số phiếu
 * @param docDate           ngày phiếu = ngày hạch toán
 * @param orgUnitId         đơn vị của kho xuất = đơn vị của bút toán
 * @param customerId        khách hàng của đơn bán
 * @param salesOrderId      đơn bán
 * @param warehouseId       kho xuất
 * @param byGroup           giá vốn hàng xuất từ kho thường theo nhóm hạch toán (kho hàng gửi bán thì mọi nhóm là 0)
 * @param consignmentAmount giá vốn hàng xuất từ kho hàng gửi bán (157)
 * @param totalCost         tổng giá vốn (= tổng {@code byGroup} + {@code consignmentAmount}), bên 632
 * @param reversal          đây là phiếu đảo
 * @param lines             các dòng xuất (để đối chiếu, bộ hạch toán không dùng)
 */
public record GoodsDelivered(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID customerId,
        UUID salesOrderId,
        UUID warehouseId,
        GroupAmounts byGroup,
        BigDecimal consignmentAmount,
        BigDecimal totalCost,
        boolean reversal,
        List<Line> lines)
        implements PostableEvent {

    public GoodsDelivered {
        lines = List.copyOf(lines);
    }

    /** SAL-DLV: giao hàng theo đơn bán. */
    public static final String EVENT_TYPE = "sal.GoodsDelivered";

    public static final String EVENT_CODE = "SAL-DLV";

    /** SAL-DLV-REV: đảo phiếu xuất theo đơn bán. */
    public static final String EVENT_TYPE_REVERSAL = "sal.GoodsDeliveryReversed";

    public static final String EVENT_CODE_REVERSAL = "SAL-DLV-REV";

    /**
     * Một dòng xuất.
     *
     * @param stockMoveLineId  dòng phiếu kho
     * @param salesOrderLineId dòng đơn bán
     * @param itemId           mặt hàng
     * @param baseQuantity     số lượng xuất theo đơn vị cơ sở
     * @param cost             giá vốn (VND)
     */
    public record Line(
            UUID stockMoveLineId, UUID salesOrderLineId, UUID itemId, BigDecimal baseQuantity, BigDecimal cost) {}
}
