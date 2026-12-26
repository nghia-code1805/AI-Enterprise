package vn.mep.purchasing.events;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.ReversalEvent;

/**
 * Sự kiện <b>PUR-CN-REV</b> (ADR 0068): phiếu đảo của chứng từ giảm công nợ được duyệt đủ cấp; công nợ của hóa đơn gốc mở lại. Phần giảm giá
 * chia khác lúc đầu thì có thêm {@link PurchaseRevalued}.
 *
 * @param documentType       luôn là {@link SupplierCreditNoteRecorded#DOCUMENT_TYPE}
 * @param documentId         id phiếu đảo
 * @param reversedDocumentId id chứng từ gốc
 */
public record SupplierCreditNoteReversed(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID reversedDocumentId)
        implements ReversalEvent {

    public static final String EVENT_TYPE = "pur.SupplierCreditNoteReversed";

    public static final String EVENT_CODE = "PUR-CN-REV";
}
