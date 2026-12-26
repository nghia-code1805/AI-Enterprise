package vn.mep.purchasing.events;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.ReversalEvent;

/**
 * Sự kiện <b>PUR-INV-REV</b>, <b>PUR-SVC-REV</b>, <b>FA-ACQ-REV</b> (ADR 0068): phiếu đảo của hóa đơn mua hàng hóa, dịch vụ, tài sản được duyệt
 * đủ cấp. Bộ hạch toán ghi ảnh đổi bên của bút toán hóa đơn gốc; giá trị tồn chia khác lúc đầu thì có thêm {@link PurchaseRevalued}.
 *
 * @param documentId         id phiếu đảo
 * @param docDate            ngày phiếu đảo = ngày hạch toán
 * @param reversedDocumentId id hóa đơn gốc
 */
public record SupplierInvoiceReversed(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID reversedDocumentId)
        implements ReversalEvent {

    public static final String EVENT_TYPE_GOODS = "pur.SupplierInvoiceReversed";
    public static final String EVENT_CODE_GOODS = "PUR-INV-REV";

    public static final String EVENT_TYPE_SERVICE = "pur.ServiceInvoiceReversed";
    public static final String EVENT_CODE_SERVICE = "PUR-SVC-REV";

    public static final String EVENT_TYPE_ASSET = "pur.FixedAssetPurchaseReversed";
    public static final String EVENT_CODE_ASSET = "FA-ACQ-REV";
}
