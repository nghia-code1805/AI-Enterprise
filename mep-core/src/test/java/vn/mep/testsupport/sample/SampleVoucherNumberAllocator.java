package vn.mep.testsupport.sample;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.platform.internal.document.DocumentNumberAllocator;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;

/**
 * Bộ cấp số mẫu của test, thay cho bộ cấp số thật của GĐ 0 ({@code plt.doc_sequence}): chỉ cấp số cho loại
 * {@link SampleVoucher#DOCUMENT_TYPE}, dạng {@code SV-<năm>-<số tăng dần>}; loại khác thì {@code NUMBERING_UNAVAILABLE} như bộ
 * cấp số mặc định. Bộ đếm nằm trong bộ nhớ và dùng chung cả lượt chạy nên số không trùng giữa các test (mà không cần bảng).
 * <p>
 * Nạp trong cấu hình dùng chung của mọi test tích hợp ({@code MepTestDatabaseConfiguration}) để context Spring không tách đôi.
 */
@TestComponent
public class SampleVoucherNumberAllocator implements DocumentNumberAllocator {

    private final AtomicLong sequence = new AtomicLong();

    @Override
    public String allocate(UUID tenantId, String documentType, LocalDate docDate) {
        if (!SampleVoucher.DOCUMENT_TYPE.equals(documentType)) {
            throw new BusinessException(
                    DocumentErrorCode.NUMBERING_UNAVAILABLE,
                    "Loại chứng từ " + documentType + " chưa có quy tắc đánh số trong cấu hình thử nghiệm.");
        }
        return "SV-" + docDate.getYear() + "-" + String.format("%06d", sequence.incrementAndGet());
    }
}
