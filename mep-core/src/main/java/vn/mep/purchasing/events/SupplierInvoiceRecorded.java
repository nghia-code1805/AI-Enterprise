package vn.mep.purchasing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>PUR-INV</b> (thiết kế GĐ 2 mục 5.3, ADR 0048): hóa đơn mua hàng hóa được duyệt đủ cấp. Bộ hạch toán ghi
 * <ul>
 *   <li>Nợ 3388 theo nhà cung cấp {@link #grClearing} (giá tạm của phần hàng hóa đơn đóng);</li>
 *   <li>Nợ 1331 {@link #vatAmount};</li>
 *   <li>Nợ tài khoản của nhóm {@link #priceIncreaseByGroup} và Nợ 632 {@link #cogsIncrease} (giá hóa đơn cao hơn giá tạm: phần
 *       hàng còn tồn và phần đã xuất);</li>
 *   <li>Có 331 theo nhà cung cấp {@link #payable} kèm hạn {@link #dueDate}: một khoản công nợ mở cho hóa đơn, phiếu chi đóng
 *       bằng {@code SUPPLIER_INVOICE} + id hóa đơn;</li>
 *   <li>Có tài khoản của nhóm {@link #priceDecreaseByGroup} và Có 632 {@link #cogsDecrease} (giá hóa đơn thấp hơn giá tạm).</li>
 * </ul>
 * Hai chiều tách riêng vì số tiền của sự kiện không âm. Cân: {@code payable = grClearing + vatAmount + tăng − giảm}. Số tiền
 * (VND nguyên) ra JSON thành chuỗi; tên thành phần là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType         luôn là {@value #DOCUMENT_TYPE}
 * @param documentId           id hóa đơn mua
 * @param docNo                số chứng từ {@code HDMV-…}
 * @param docDate              ngày hạch toán
 * @param orgUnitId            đơn vị của hóa đơn
 * @param supplierId           nhà cung cấp
 * @param invoiceSeries        ký hiệu hóa đơn của nhà cung cấp
 * @param invoiceNo            số hóa đơn của nhà cung cấp
 * @param invoiceDate          ngày hóa đơn
 * @param dueDate              hạn thanh toán của khoản công nợ mở
 * @param grClearing           giá tạm được đóng (Nợ 3388)
 * @param vatAmount            thuế GTGT đầu vào (Nợ 1331)
 * @param payable              phải trả (Có 331)
 * @param priceIncreaseByGroup chênh lệch tăng vào giá trị tồn theo nhóm (Nợ 15x)
 * @param priceDecreaseByGroup chênh lệch giảm vào giá trị tồn theo nhóm (Có 15x)
 * @param cogsIncrease         chênh lệch tăng của hàng đã xuất (Nợ 632)
 * @param cogsDecrease         chênh lệch giảm của hàng đã xuất (Có 632)
 */
public record SupplierInvoiceRecorded(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID supplierId,
        @Nullable String invoiceSeries,
        String invoiceNo,
        LocalDate invoiceDate,
        LocalDate dueDate,
        BigDecimal grClearing,
        BigDecimal vatAmount,
        BigDecimal payable,
        GroupAmounts priceIncreaseByGroup,
        GroupAmounts priceDecreaseByGroup,
        BigDecimal cogsIncrease,
        BigDecimal cogsDecrease)
        implements PostableEvent {

    public SupplierInvoiceRecorded {
        BigDecimal expected = grClearing
                .add(vatAmount)
                .add(priceIncreaseByGroup.total())
                .add(cogsIncrease)
                .subtract(priceDecreaseByGroup.total())
                .subtract(cogsDecrease);
        if (payable.compareTo(expected) != 0) {
            throw new IllegalArgumentException("PUR-INV không cân: phải trả " + payable + " khác " + expected + ".");
        }
    }

    /** Loại chứng từ nguồn (khóa của bộ cấp số, luồng duyệt và cổng {@code DocumentPostingTarget}). */
    public static final String DOCUMENT_TYPE = "SUPPLIER_INVOICE";

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "pur.SupplierInvoiceRecorded";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "PUR-INV";
}
