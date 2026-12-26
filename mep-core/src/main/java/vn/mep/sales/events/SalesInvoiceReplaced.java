package vn.mep.sales.events;

import java.time.LocalDate;
import java.util.UUID;
import vn.mep.platform.kernel.ReversalEvent;

/**
 * Sự kiện <b>SAL-INV-REV</b> (ADR 0069): hóa đơn cũ hết hiệu lực vì hóa đơn thay thế đã phát hành. Bộ hạch toán ghi ảnh đổi bên của bút
 * toán hóa đơn cũ ở ngày hóa đơn mới, và chuyển các phiếu thu đang đóng hóa đơn cũ sang hóa đơn mới. Phát cùng lúc với
 * {@link SalesInvoiceIssued} của hóa đơn mới; vào sổ theo thứ tự nào cũng ra cùng số.
 *
 * @param documentId         id hóa đơn thay thế: nguồn của cả hai bút toán, vì hóa đơn cũ không có chứng từ đảo riêng
 * @param docNo              số hóa đơn điện tử mới {@code <ký hiệu>-<số>}
 * @param docDate            ngày hóa đơn điện tử mới = ngày hạch toán
 * @param reversedDocumentId id hóa đơn cũ
 * @param replacesOriginal   luôn là {@code true}: xem {@link ReversalEvent}
 */
public record SalesInvoiceReplaced(
        String documentType,
        UUID documentId,
        String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID reversedDocumentId,
        boolean replacesOriginal)
        implements ReversalEvent {

    public static final String EVENT_TYPE = "sal.SalesInvoiceReplaced";

    public static final String EVENT_CODE = "SAL-INV-REV";
}
