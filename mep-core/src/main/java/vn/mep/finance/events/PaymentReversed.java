package vn.mep.finance.events;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.ReversalEvent;

/**
 * Sự kiện <b>FIN-PAY-REV</b> (ADR 0067): phiếu đảo của một phiếu chi, mọi loại phiếu chi, được duyệt đủ cấp. Bộ hạch toán ghi ảnh đổi bên của bút toán phiếu gốc và mở
 * lại công nợ mà phiếu gốc đã đóng.
 *
 * @param documentId         id phiếu đảo
 * @param docDate            ngày phiếu đảo = ngày hạch toán
 * @param reversedDocumentId id phiếu gốc
 */
public record PaymentReversed(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID reversedDocumentId)
        implements ReversalEvent {

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "fin.PaymentReversed";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "FIN-PAY-REV";
}
