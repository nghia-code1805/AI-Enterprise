package vn.mep.manufacturing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Phiếu kho của lệnh sản xuất đã ghi sổ (ADR 0051). Một record cho sáu mã sự kiện, phân biệt bằng loại sự kiện của outbox:
 * <ul>
 *   <li><b>MFG-ISS</b> ({@link #EVENT_TYPE_ISSUE}): xuất nguyên vật liệu, hoặc đảo phiếu trả: Nợ 621 / Có tài khoản của nhóm;</li>
 *   <li><b>MFG-RET</b> ({@link #EVENT_TYPE_RETURN}): trả nguyên vật liệu, hoặc đảo phiếu xuất: Nợ tài khoản của nhóm / Có 621;</li>
 *   <li><b>MFG-RCV</b> ({@link #EVENT_TYPE_RECEIPT}): nhập sản phẩm theo giá tạm tính: Nợ tài khoản của nhóm / Có 154 của lệnh;</li>
 *   <li><b>MFG-RCV-REV</b> ({@link #EVENT_TYPE_RECEIPT_REVERSAL}): đảo phiếu nhập sản phẩm;</li>
 *   <li><b>MFG-SCR</b> ({@link #EVENT_TYPE_SCRAP}): nhập phế liệu thu hồi: Nợ tài khoản của nhóm / Có 154 của lệnh;</li>
 *   <li><b>MFG-SCR-REV</b> ({@link #EVENT_TYPE_SCRAP_REVERSAL}): đảo phiếu nhập phế liệu.</li>
 * </ul>
 * Dòng tài khoản tồn kho ghi ở đơn vị của kho ({@link #orgUnitId}), dòng 621 và 154 của lệnh ghi ở phân xưởng ({@link #workshopId}).
 * Chứng từ nguồn là phiếu kho, đã {@code POSTED} lúc duyệt nên bộ hạch toán không đặt trạng thái. Số tiền (VND nguyên) ra JSON thành
 * chuỗi; tên thành phần là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType      loại phiếu kho ({@code STOCK_ISSUE} hoặc {@code STOCK_RECEIPT})
 * @param documentId        id phiếu kho
 * @param docNo             số phiếu
 * @param docDate           ngày phiếu = ngày hạch toán
 * @param orgUnitId         đơn vị của kho
 * @param productionOrderId lệnh sản xuất
 * @param workshopId        phân xưởng thực hiện lệnh
 * @param warehouseId       kho
 * @param byGroup           giá trị theo nhóm hạch toán của mặt hàng
 * @param total             tổng giá trị (= tổng {@code byGroup}), bên 621 hoặc 154
 * @param reversal          phiếu kho là phiếu đảo
 * @param lines             các dòng (để đối chiếu, bộ hạch toán không dùng)
 */
public record ProductionStockMoved(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID productionOrderId,
        UUID workshopId,
        UUID warehouseId,
        GroupAmounts byGroup,
        BigDecimal total,
        boolean reversal,
        List<Line> lines)
        implements PostableEvent {

    public static final String EVENT_TYPE_ISSUE = "mfg.MaterialIssued";

    public static final String EVENT_CODE_ISSUE = "MFG-ISS";

    public static final String EVENT_TYPE_RETURN = "mfg.MaterialReturned";

    public static final String EVENT_CODE_RETURN = "MFG-RET";

    public static final String EVENT_TYPE_RECEIPT = "mfg.FinishedGoodsReceived";

    public static final String EVENT_CODE_RECEIPT = "MFG-RCV";

    public static final String EVENT_TYPE_RECEIPT_REVERSAL = "mfg.FinishedGoodsReceiptReversed";

    public static final String EVENT_CODE_RECEIPT_REVERSAL = "MFG-RCV-REV";

    public static final String EVENT_TYPE_SCRAP = "mfg.ScrapRecovered";

    public static final String EVENT_CODE_SCRAP = "MFG-SCR";

    public static final String EVENT_TYPE_SCRAP_REVERSAL = "mfg.ScrapRecoveryReversed";

    public static final String EVENT_CODE_SCRAP_REVERSAL = "MFG-SCR-REV";

    public ProductionStockMoved {
        lines = List.copyOf(lines);
    }

    /**
     * Một dòng phiếu.
     *
     * @param stockMoveLineId dòng phiếu kho
     * @param sourceLineId    dòng định mức của lệnh; id của lệnh khi là nhập sản phẩm
     * @param itemId          mặt hàng
     * @param baseQuantity    số lượng theo đơn vị cơ sở
     * @param amount          giá trị (VND)
     */
    public record Line(
            UUID stockMoveLineId, UUID sourceLineId, UUID itemId, BigDecimal baseQuantity, BigDecimal amount) {}
}
