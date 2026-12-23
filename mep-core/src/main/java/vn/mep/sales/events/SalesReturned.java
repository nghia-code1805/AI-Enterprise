package vn.mep.sales.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>SAL-RET</b> (mục 6, ADR 0048): hóa đơn điều chỉnh giảm cho hàng bán bị trả lại hoặc giảm giá đã phát hành. Bộ hạch toán ghi
 * Nợ 521 ({@link #revenueReduction}), Nợ 33311 ({@link #vatAmount}) / Có 131 theo khách hàng ({@link #total}), đóng khoản mở của hóa đơn
 * gốc ({@link #invoiceId}); phần vượt số còn mở (hóa đơn đã thu tiền) nằm lại làm khoản phải trả khách bên Có 131.
 *
 * @param documentType     luôn là {@value #DOCUMENT_TYPE}
 * @param documentId       id chứng từ trả lại
 * @param docNo            số hóa đơn điều chỉnh {@code <ký hiệu>-<số>}
 * @param docDate          ngày hóa đơn điều chỉnh = ngày hạch toán
 * @param orgUnitId        đơn vị bán hàng
 * @param customerId       khách hàng
 * @param invoiceId        hóa đơn gốc
 * @param internalNo       số chứng từ nội bộ {@code TL-…}
 * @param revenueReduction giảm doanh thu, trước thuế
 * @param vatAmount        giảm thuế GTGT đầu ra
 * @param total            giảm phải thu
 */
public record SalesReturned(
        String documentType,
        UUID documentId,
        String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID customerId,
        UUID invoiceId,
        String internalNo,
        BigDecimal revenueReduction,
        BigDecimal vatAmount,
        BigDecimal total)
        implements PostableEvent {

    /** Loại chứng từ nguồn. */
    public static final String DOCUMENT_TYPE = "SALES_RETURN";

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "sal.SalesReturned";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "SAL-RET";
}
