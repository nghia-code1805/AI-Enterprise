package vn.mep.testsupport.sample;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.platform.internal.document.DocumentNumberAllocator;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;

/**
 * Bộ cấp số mẫu của test, thay cho bộ cấp số thật của GĐ 0 ({@code plt.doc_sequence}): chỉ cấp số cho loại
 * {@link SampleVoucher#DOCUMENT_TYPE}, dạng {@code SV-<năm>-<6 chữ số>}; loại khác thì {@code NUMBERING_UNAVAILABLE} như bộ
 * cấp số mặc định. Mỗi bộ ba (tenant, loại, năm) có một bộ đếm riêng bắt đầu từ 1, nên số đầu tiên của một tenant mới trong
 * một năm là {@code SV-<năm>-000001} (như bộ cấp số thật sẽ cấp) và hai tenant không dẫm lên nhau. An toàn đa luồng: hai lần duyệt
 * đồng thời của cùng một tenant nhận hai số khác nhau. Bộ đếm nằm trong bộ nhớ và dùng chung cả lượt chạy (mỗi test dùng
 * tenant riêng nên số không trùng giữa các test), không cần bảng.
 * <p>
 * Nạp trong cấu hình dùng chung của mọi test tích hợp ({@code MepTestDatabaseConfiguration}) để context Spring không tách đôi.
 * <p>
 * <b>Phải xóa khi GĐ 0 thêm bộ cấp số thật của {@code platform}.</b> {@code DefaultDocumentLifecycle} lấy bộ cấp số bằng
 * {@code ObjectProvider.getIfAvailable}, mà có hai bean {@link DocumentNumberAllocator} thì ném
 * {@code NoUniqueBeanDefinitionException} ở mọi test tích hợp có duyệt chứng từ. Cách gỡ: xóa lớp này và dòng
 * {@code @Import} của nó ở {@code MepTestDatabaseConfiguration}, rồi cấu hình đánh số cho loại {@link SampleVoucher#DOCUMENT_TYPE}
 * bằng dữ liệu của {@code plt.doc_sequence} trong test (giữ bộ test {@code DocumentLifecycleIT} chạy trên bộ cấp số thật). Ứng dụng đo tải
 * ({@code vn.mep.testsupport.perf}, M6) có bản sao riêng {@code PerfNumberAllocator} (đăng ký ở {@code PerfConfiguration}, số có thêm thời điểm khởi động
 * để chạy lại trên cùng database không trùng): cũng phải gỡ ở bước đó, xóa lớp và bean {@code perfNumberAllocator}, rồi để ứng dụng đo tải dùng bộ cấp
 * số thật (cấu hình đánh số của loại {@code SAMPLE_VOUCHER} cho hai tenant mẫu qua dữ liệu {@code plt.doc_sequence}); nếu không, {@code NoUniqueBeanDefinitionException}
 * ở ứng dụng đo tải. Nếu
 * cần giữ bản này song song thì đánh dấu {@code @Primary}, nhưng đó là lối tạm: nó che bộ cấp số thật khỏi các test.
 */
@TestComponent
public class SampleVoucherNumberAllocator implements DocumentNumberAllocator {

    /** Khóa của một bộ đếm: tenant, loại chứng từ, năm của ngày chứng từ. */
    private record Counter(UUID tenantId, String documentType, int year) {}

    private final ConcurrentHashMap<Counter, AtomicLong> counters = new ConcurrentHashMap<>();

    @Override
    public String allocate(UUID tenantId, String documentType, LocalDate docDate) {
        if (!SampleVoucher.DOCUMENT_TYPE.equals(documentType)) {
            throw new BusinessException(
                    DocumentErrorCode.NUMBERING_UNAVAILABLE,
                    "Loại chứng từ " + documentType + " chưa có quy tắc đánh số trong cấu hình thử nghiệm.");
        }
        long next = counters.computeIfAbsent(
                        new Counter(tenantId, documentType, docDate.getYear()), key -> new AtomicLong())
                .incrementAndGet();
        return "SV-" + docDate.getYear() + "-" + String.format("%06d", next);
    }
}
