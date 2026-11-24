package vn.mep.platform.internal.document;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.DocumentEntity;

/**
 * Thông tin của một chứng từ đủ để luồng duyệt quyết định (loại, đơn vị, ngày, người lập), không kèm thực thể: điểm mở
 * rộng {@link ApprovalFlowResolver} không phụ thuộc kiểu chứng từ của module nào. Giá trị tiền của chứng từ (để duyệt theo hạn
 * mức) chưa nằm ở đây: bổ sung khi GĐ 0 làm luồng duyệt theo ngưỡng.
 *
 * @param tenantId     tenant của chứng từ (lấy từ {@code TenantContext})
 * @param documentType mã loại chứng từ, khớp {@link DocumentEntity#DOCUMENT_TYPE_FORMAT}
 * @param documentId   id chứng từ
 * @param createdBy    người lập chứng từ
 * @param orgUnitId    đơn vị lập chứng từ
 * @param docDate      ngày chứng từ
 */
public record DocumentRef(
        UUID tenantId, String documentType, UUID documentId, UUID createdBy, UUID orgUnitId, LocalDate docDate) {

    public DocumentRef {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(documentType, "documentType");
        Objects.requireNonNull(documentId, "documentId");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(orgUnitId, "orgUnitId");
        Objects.requireNonNull(docDate, "docDate");
        if (!DocumentEntity.DOCUMENT_TYPE_FORMAT.matcher(documentType).matches()) {
            throw new IllegalArgumentException("Mã loại chứng từ phải khớp " + DocumentEntity.DOCUMENT_TYPE_FORMAT
                    + " (chữ hoa, số, gạch dưới, 2–30 ký tự), nhận \"" + documentType + "\".");
        }
    }
}
