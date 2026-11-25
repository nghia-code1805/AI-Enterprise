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
 * <p>
 * <b>Phải xóa khi GĐ 0 thêm bộ cấp số thật của {@code platform}.</b> {@code DefaultDocumentLifecycle} lấy bộ cấp số bằng
 * {@code ObjectProvider.getIfAvailable}, mà có hai bean {@link DocumentNumberAllocator} thì ném
 * {@code NoUniqueBeanDefinitionException} ở mọi test tích hợp có duyệt chứng từ. Cách gỡ: xóa lớp này và dòng
 * {@code @Import} của nó ở {@code MepTestDatabaseConfiguration}, rồi cấu hình đánh số cho loại {@link SampleVoucher#DOCUMENT_TYPE}
 * bằng dữ liệu của {@code plt.doc_sequence} trong test (giữ bộ test {@code DocumentLifecycleIT} chạy trên bộ cấp số thật). Nếu
 * cần giữ bản này song song thì đánh dấu {@code @Primary}, nhưng đó là lối tạm: nó che bộ cấp số thật khỏi các test.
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
