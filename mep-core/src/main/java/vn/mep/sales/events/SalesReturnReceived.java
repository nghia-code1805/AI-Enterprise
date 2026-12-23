package vn.mep.sales.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Hàng bán bị trả lại đã nhập kho (thiết kế GĐ 2 mục 6.6, D-7). Một record cho hai mã sự kiện:
 * <ul>
 *   <li><b>SAL-RET-GR</b> ({@link #EVENT_TYPE}): Nợ tài khoản của nhóm hàng ({@link #byGroup}) / Có 632 ({@link #totalCost});</li>
 *   <li><b>SAL-RET-REV</b> ({@link #EVENT_TYPE_REVERSAL}): phiếu đảo của phiếu nhập đó, đổi bên.</li>
 * </ul>
 * Chứng từ nguồn là phiếu kho ({@code STOCK_RECEIPT}), đã {@code POSTED} lúc duyệt.
 *
 * @param documentId    id phiếu nhập (hoặc phiếu đảo)
 * @param orgUnitId     đơn vị của kho nhận
 * @param salesReturnId chứng từ trả lại
 * @param byGroup       giá vốn nhập lại theo nhóm hạch toán, theo giá vốn của lần giao gốc
 * @param totalCost     tổng giá vốn nhập lại
 */
public record SalesReturnReceived(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID customerId,
        UUID salesReturnId,
        GroupAmounts byGroup,
        BigDecimal totalCost)
        implements PostableEvent {

    /** SAL-RET-GR: nhập kho hàng trả lại. */
    public static final String EVENT_TYPE = "sal.SalesReturnReceived";

    public static final String EVENT_CODE = "SAL-RET-GR";

    /** SAL-RET-REV: đảo phiếu nhập hàng trả lại. */
    public static final String EVENT_TYPE_REVERSAL = "sal.SalesReturnReceiptReversed";

    public static final String EVENT_CODE_REVERSAL = "SAL-RET-REV";
}
