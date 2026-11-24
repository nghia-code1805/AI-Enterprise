package vn.mep.platform.internal.document;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Điểm mở rộng: cấp số chứng từ lúc duyệt (mục 12.2). GĐ 0 cài đặt thật theo {@code plt.doc_sequence} (tenant + loại +
 * năm, {@code SELECT … FOR UPDATE} để hai người duyệt đồng thời không ra trùng số); cho tới lúc đó
 * {@code UnconfiguredDocumentNumberAllocator} từ chối cấp số.
 * <p>
 * Được gọi <b>trong cùng transaction</b> với việc duyệt: transaction rollback thì số cấp cũng mất theo, không để lại lỗ
 * hổng trong dãy số. Cài đặt chạy dưới {@code TenantContext} của người gọi.
 */
public interface DocumentNumberAllocator {

    /**
     * Cấp số kế tiếp.
     *
     * @param tenantId     tenant của chứng từ
     * @param documentType mã loại chứng từ
     * @param docDate      ngày chứng từ (quyết định năm của dãy số)
     * @return số chứng từ, 1–30 ký tự, duy nhất trong tenant
     * @throws vn.mep.platform.kernel.BusinessException {@code NUMBERING_UNAVAILABLE} khi chưa cấp được số
     */
    String allocate(UUID tenantId, String documentType, LocalDate docDate);
}
