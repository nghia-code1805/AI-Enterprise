package vn.mep.purchasing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>PUR-CN</b> (ADR 0068): chứng từ giảm công nợ nhà cung cấp được duyệt đủ cấp. Bộ hạch toán ghi
 * <ul>
 *   <li>Nợ 331 theo nhà cung cấp {@link #payable}, đóng công nợ của hóa đơn gốc {@link #invoiceId}; phần dư là khoản nhà cung cấp còn nợ;</li>
 *   <li>Có 1331 {@link #vatAmount}, Có 3388 {@link #grClearing} (giá tạm của hàng trả);</li>
 *   <li>giảm giá: Có tài khoản của nhóm {@link #priceDecreaseByGroup} (phần còn tồn), Có 632 {@link #cogsDecrease} (phần đã xuất);</li>
 *   <li>trả hàng: chênh giữa tiền giảm và giá tạm vào Nợ 632 {@link #cogsIncrease} hoặc Có 632 {@link #cogsDecrease}.</li>
 * </ul>
 *
 * @param documentType  luôn là {@value #DOCUMENT_TYPE}
 * @param documentId    id chứng từ
 * @param docNo         số {@code GCN-…}
 * @param docDate       ngày hạch toán
 * @param orgUnitId     đơn vị của hóa đơn gốc
 * @param supplierId    nhà cung cấp
 * @param invoiceId     hóa đơn mua gốc
 * @param invoiceSeries ký hiệu hóa đơn điều chỉnh
 * @param invoiceNo     số hóa đơn điều chỉnh
 * @param invoiceDate   ngày hóa đơn điều chỉnh
 */
public record SupplierCreditNoteRecorded(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID supplierId,
        UUID invoiceId,
        @Nullable String invoiceSeries,
        String invoiceNo,
        LocalDate invoiceDate,
        BigDecimal payable,
        BigDecimal vatAmount,
        BigDecimal grClearing,
        GroupAmounts priceDecreaseByGroup,
        BigDecimal cogsIncrease,
        BigDecimal cogsDecrease)
        implements PostableEvent {

    public SupplierCreditNoteRecorded {
        BigDecimal credit =
                vatAmount.add(grClearing).add(priceDecreaseByGroup.total()).add(cogsDecrease);
        if (payable.add(cogsIncrease).compareTo(credit) != 0) {
            throw new IllegalArgumentException(
                    "PUR-CN không cân: Nợ " + payable.add(cogsIncrease) + " khác Có " + credit + ".");
        }
    }

    /** Loại chứng từ nguồn (khóa của bộ cấp số, luồng duyệt và cổng {@code DocumentPostingTarget}). */
    public static final String DOCUMENT_TYPE = "SUPPLIER_CREDIT_NOTE";

    public static final String EVENT_TYPE = "pur.SupplierCreditNoteRecorded";

    public static final String EVENT_CODE = "PUR-CN";
}
