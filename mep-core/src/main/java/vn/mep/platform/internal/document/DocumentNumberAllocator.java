package vn.mep.platform.internal.document;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Điểm mở rộng: cấp số chứng từ lúc duyệt (mục 9.4, 12.2). Bản thật là {@code DatabaseDocumentNumberAllocator}, cấp theo
 * {@code plt.doc_sequence} (tenant + loại + năm của ngày chứng từ) và khóa dòng bộ đếm để hai người duyệt đồng thời không ra
 * trùng số; {@code UnconfiguredDocumentNumberAllocator} chỉ còn là chỗ dự phòng khi context không có bean nào.
 * <p>
 * Được gọi <b>trong cùng transaction</b> với việc duyệt: transaction rollback thì số cấp cũng mất theo, không để lại lỗ
 * hổng trong dãy số. Cài đặt chạy dưới {@code TenantContext} của người gọi.
 */
public interface DocumentNumberAllocator {

    /**
     * Cấp số kế tiếp.
     *
     * @param tenantId     tenant của chứng từ
     * @param documentType mã loại chứng từ (khóa của dãy số)
     * @param numberPrefix mã loại ngắn đứng đầu số ({@code DocumentEntity#numberPrefix()})
     * @param docDate      ngày chứng từ (quyết định năm của dãy số)
     * @return số chứng từ, 1–30 ký tự, duy nhất trong tenant
     * @throws vn.mep.platform.kernel.BusinessException {@code NUMBERING_UNAVAILABLE} khi chưa cấp được số
     */
    String allocate(UUID tenantId, String documentType, String numberPrefix, LocalDate docDate);
}
