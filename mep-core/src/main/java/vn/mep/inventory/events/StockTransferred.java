package vn.mep.inventory.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Phiếu chuyển kho đã ghi sổ mà có bút toán (thiết kế GĐ 2 mục 4.5 và 10, D-7). Một record cho ba mã sự kiện, phân biệt bằng
 * loại sự kiện của outbox:
 * <ul>
 *   <li><b>INV-TRF</b> ({@link #EVENT_TYPE_TRANSFER}): hai kho thường khác đơn vị: Nợ tài khoản của nhóm ở đơn vị đến / Có tài
 *       khoản của nhóm ở đơn vị đi;</li>
 *   <li><b>INV-CSG-OUT</b> ({@link #EVENT_TYPE_CONSIGNMENT_OUT}): kho thường sang kho hàng gửi bán: Nợ 157 / Có tài khoản của
 *       nhóm;</li>
 *   <li><b>INV-CSG-IN</b> ({@link #EVENT_TYPE_CONSIGNMENT_IN}): kho hàng gửi bán về kho thường: Nợ tài khoản của nhóm / Có
 *       157.</li>
 * </ul>
 * Chuyển giữa hai kho thường cùng đơn vị không có sự kiện. Phiếu đảo của phiếu chuyển là chuyển ngược lại nên phát sự kiện theo
 * chiều mới (đảo INV-CSG-OUT là INV-CSG-IN). Bên Nợ ghi ở {@link #toOrgUnitId}, bên Có ở {@link #fromOrgUnitId}. Số tiền
 * (VND nguyên) ra JSON thành chuỗi; tên thành phần là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType  luôn là {@value #DOCUMENT_TYPE}
 * @param documentId    id phiếu chuyển kho
 * @param docNo         số phiếu
 * @param docDate       ngày phiếu = ngày hạch toán
 * @param orgUnitId     đơn vị của phiếu (đơn vị của kho đi)
 * @param fromWarehouseId kho đi
 * @param toWarehouseId   kho đến
 * @param fromOrgUnitId đơn vị của kho đi (bên Có)
 * @param toOrgUnitId   đơn vị của kho đến (bên Nợ)
 * @param byGroup       giá trị hàng chuyển theo nhóm hạch toán
 * @param total         tổng giá trị (= tổng {@code byGroup})
 * @param reversal      phiếu là phiếu đảo
 */
public record StockTransferred(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID fromWarehouseId,
        UUID toWarehouseId,
        UUID fromOrgUnitId,
        UUID toOrgUnitId,
        GroupAmounts byGroup,
        BigDecimal total,
        boolean reversal)
        implements PostableEvent {

    /** Loại chứng từ nguồn của sự kiện. */
    public static final String DOCUMENT_TYPE = "STOCK_TRANSFER";

    /** INV-TRF: chuyển giữa hai đơn vị. */
    public static final String EVENT_TYPE_TRANSFER = "inv.StockTransferred";

    public static final String EVENT_CODE_TRANSFER = "INV-TRF";

    /** INV-CSG-OUT: chuyển sang kho hàng gửi bán. */
    public static final String EVENT_TYPE_CONSIGNMENT_OUT = "inv.ConsignmentGoodsSent";

    public static final String EVENT_CODE_CONSIGNMENT_OUT = "INV-CSG-OUT";

    /** INV-CSG-IN: chuyển từ kho hàng gửi bán về. */
    public static final String EVENT_TYPE_CONSIGNMENT_IN = "inv.ConsignmentGoodsReturned";

    public static final String EVENT_CODE_CONSIGNMENT_IN = "INV-CSG-IN";
}
