package vn.mep.platform.internal.document;

import java.time.LocalDate;
import java.util.UUID;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;

/**
 * Bộ cấp số mặc định khi chưa có {@link DocumentNumberAllocator} nào được cấu hình: từ chối cấp số bằng
 * {@code NUMBERING_UNAVAILABLE} (503) thay vì cấp số giả. Chứng từ không duyệt được tới khi GĐ 0 cài bộ cấp số thật.
 */
final class UnconfiguredDocumentNumberAllocator implements DocumentNumberAllocator {

    @Override
    public String allocate(UUID tenantId, String documentType, LocalDate docDate) {
        throw new BusinessException(
                DocumentErrorCode.NUMBERING_UNAVAILABLE,
                "Hệ thống chưa cấu hình cách đánh số chứng từ nên chưa duyệt được chứng từ. Hãy thử lại sau hoặc liên hệ bộ phận hỗ trợ.");
    }
}
