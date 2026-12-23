package vn.mep.purchasing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FA-ACQ</b> (thiết kế GĐ 2 mục 5.3, M-10, D-17): hóa đơn mua tài sản cố định được duyệt đủ cấp. Bộ hạch toán ghi Nợ tài khoản
 * nguyên giá của từng dòng, Nợ 1332 {@link #vatAmount} / Có 331 theo nhà cung cấp {@link #payable} kèm hạn {@link #dueDate}, và tạo mỗi dòng
 * một thẻ tài sản cố định cùng transaction. Tên thành phần là hợp đồng với {@code acc.posting_rule} và phần tạo thẻ của kế toán.
 *
 * @param documentType  luôn là {@link SupplierInvoiceRecorded#DOCUMENT_TYPE}
 * @param documentId    id hóa đơn mua
 * @param docNo         số chứng từ {@code HDMV-…}
 * @param docDate       ngày hạch toán
 * @param orgUnitId     đơn vị của hóa đơn
 * @param supplierId    nhà cung cấp
 * @param invoiceSeries ký hiệu hóa đơn của nhà cung cấp
 * @param invoiceNo     số hóa đơn của nhà cung cấp
 * @param invoiceDate   ngày hóa đơn
 * @param dueDate       hạn thanh toán của khoản công nợ mở
 * @param assetLines    các tài sản
 * @param vatAmount     thuế GTGT đầu vào (Nợ 1332)
 * @param payable       phải trả (Có 331)
 */
public record FixedAssetPurchased(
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
        List<Line> assetLines,
        BigDecimal vatAmount,
        BigDecimal payable)
        implements PostableEvent {

    public FixedAssetPurchased {
        assetLines = List.copyOf(assetLines);
        BigDecimal expected = assetLines.stream().map(Line::amount).reduce(vatAmount, BigDecimal::add);
        if (payable.compareTo(expected) != 0) {
            throw new IllegalArgumentException("FA-ACQ không cân: phải trả " + payable + " khác " + expected + ".");
        }
    }

    /** Một tài sản: tên, bộ phận sử dụng, ba tài khoản, thời gian sử dụng và nguyên giá trước thuế. */
    public record Line(
            int lineNo,
            String assetName,
            UUID assetOrgUnitId,
            String assetAccountCode,
            String accumulatedAccountCode,
            String expenseAccountCode,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            BigDecimal amount) {}

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "pur.FixedAssetPurchased";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "FA-ACQ";
}
