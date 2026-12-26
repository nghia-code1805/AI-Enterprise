package vn.mep.purchasing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>PUR-RET</b> (ADR 0068): phiếu xuất trả hàng nhà cung cấp đã ghi sổ. Bộ hạch toán ghi
 * <ul>
 *   <li>Nợ 3388 theo nhà cung cấp {@link #provisional} (giá tạm của phần trả), Nợ 632 {@link #cogsIncrease} khi giá xuất cao hơn;</li>
 *   <li>Có tài khoản của nhóm {@link #byGroup} (giá xuất kho), Có 632 {@link #cogsDecrease} khi giá xuất thấp hơn.</li>
 * </ul>
 * Công nợ chỉ giảm khi có chứng từ giảm công nợ (PUR-CN).
 *
 * @param documentType    luôn là {@value #DOCUMENT_TYPE}
 * @param documentId      id phiếu xuất
 * @param docDate         ngày phiếu = ngày hạch toán
 * @param orgUnitId       đơn vị của kho xuất
 * @param supplierId      nhà cung cấp của đơn mua
 * @param purchaseOrderId đơn mua
 * @param lines           các dòng (để đối chiếu, bộ hạch toán không dùng)
 */
public record GoodsReturned(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID supplierId,
        UUID purchaseOrderId,
        GroupAmounts byGroup,
        BigDecimal provisional,
        BigDecimal cogsIncrease,
        BigDecimal cogsDecrease,
        List<Line> lines)
        implements PostableEvent {

    public GoodsReturned {
        lines = List.copyOf(lines);
        if (provisional.add(cogsIncrease).compareTo(byGroup.total().add(cogsDecrease)) != 0) {
            throw new IllegalArgumentException("PUR-RET không cân: giá tạm " + provisional + ", giá xuất "
                    + byGroup.total() + ", 632 " + cogsIncrease + "/" + cogsDecrease + ".");
        }
    }

    /** Loại chứng từ nguồn: phiếu xuất kho, đã {@code POSTED} lúc duyệt. */
    public static final String DOCUMENT_TYPE = "STOCK_ISSUE";

    public static final String EVENT_TYPE = "pur.GoodsReturned";

    public static final String EVENT_CODE = "PUR-RET";

    /**
     * Một dòng trả.
     *
     * @param receiptLineId   dòng nhận hàng
     * @param baseQuantity    số trả theo đơn vị cơ sở
     * @param provisional     giá tạm (VND)
     * @param cost            giá xuất kho (VND)
     */
    public record Line(
            UUID stockMoveLineId,
            UUID receiptLineId,
            UUID itemId,
            BigDecimal baseQuantity,
            BigDecimal provisional,
            BigDecimal cost) {}
}
