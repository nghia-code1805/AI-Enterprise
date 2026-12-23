package vn.mep.sales.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>SAL-INV</b> (mục 6, ADR 0048 và 0049): hóa đơn bán đã phát hành hóa đơn điện tử. Bộ hạch toán ghi Nợ 131 theo khách hàng
 * ({@link #receivable}, một khoản mở mang {@link #dueDate}) / Có 511 ({@link #revenue}), Có 33311 ({@link #vatAmount}), rồi đặt hóa
 * đơn {@code POSTED}. Số tiền (VND nguyên) ra JSON thành chuỗi; tên thành phần là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType luôn là {@value #DOCUMENT_TYPE}
 * @param documentId   id hóa đơn bán
 * @param docNo        số hóa đơn điện tử {@code <ký hiệu>-<số>}: khoản mở 131 và bút toán mang số này (ADR 0049)
 * @param docDate      ngày hóa đơn điện tử = ngày hạch toán (D-12)
 * @param orgUnitId    đơn vị bán hàng = đơn vị của bút toán
 * @param customerId   khách hàng
 * @param internalNo   số chứng từ nội bộ {@code HDB-…}
 * @param dueDate      hạn thu
 * @param receivable   tổng thanh toán
 * @param revenue      doanh thu (sau chiết khấu, trước thuế)
 * @param vatAmount    thuế GTGT đầu ra
 */
public record SalesInvoiceIssued(
        String documentType,
        UUID documentId,
        String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID customerId,
        String internalNo,
        LocalDate dueDate,
        BigDecimal receivable,
        BigDecimal revenue,
        BigDecimal vatAmount)
        implements PostableEvent {

    /** Loại chứng từ nguồn (khóa của bộ cấp số, luồng duyệt và cổng {@code DocumentPostingTarget}). */
    public static final String DOCUMENT_TYPE = "SALES_INVOICE";

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "sal.SalesInvoiceIssued";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "SAL-INV";
}
