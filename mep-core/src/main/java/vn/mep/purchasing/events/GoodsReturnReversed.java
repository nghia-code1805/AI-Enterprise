package vn.mep.purchasing.events;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.ReversalEvent;

/**
 * Sự kiện <b>PUR-RET-REV</b> (ADR 0068): phiếu đảo của phiếu xuất trả nhà cung cấp đã ghi sổ; hàng về lại kho đúng giá đã xuất.
 *
 * @param documentType       luôn là {@link GoodsReturned#DOCUMENT_TYPE}
 * @param documentId         id phiếu đảo
 * @param reversedDocumentId id phiếu xuất trả gốc
 */
public record GoodsReturnReversed(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID reversedDocumentId)
        implements ReversalEvent {

    public static final String EVENT_TYPE = "pur.GoodsReturnReversed";

    public static final String EVENT_CODE = "PUR-RET-REV";
}
