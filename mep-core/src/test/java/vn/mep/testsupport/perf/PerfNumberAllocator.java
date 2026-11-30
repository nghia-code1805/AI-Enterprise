package vn.mep.testsupport.perf;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import vn.mep.platform.internal.document.DocumentNumberAllocator;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.testsupport.sample.SampleVoucher;

/**
 * Bộ cấp số của ứng dụng đo tải, thay {@code SampleVoucherNumberAllocator} của test. Bộ cấp số mẫu đếm trong bộ nhớ từ 1 mỗi lần khởi
 * động, mà bảng chứng từ mẫu có chỉ mục duy nhất {@code (tenant_id, doc_no)}: chạy ứng dụng đo tải lần thứ hai trên cùng database (bật
 * rồi tắt luồng ảo, chạy lại sau khi chỉnh) sẽ cấp lại {@code SV-<năm>-000001} và mọi lần duyệt hỏng vì trùng số. Ở đây số có thêm một
 * đoạn theo thời điểm khởi động ({@code SV-<năm>-<giây khởi động, cơ số 36>-<số tăng dần>}, vừa {@code varchar(30)}) nên hai lần chạy
 * không bao giờ trùng nhau; trong một lần chạy mỗi (tenant, loại, năm) có một bộ đếm riêng, an toàn đa luồng.
 */
final class PerfNumberAllocator implements DocumentNumberAllocator {

    private record Counter(UUID tenantId, String documentType, int year) {}

    private final String runTag = Long.toString(Instant.now().getEpochSecond(), 36);
    private final ConcurrentHashMap<Counter, AtomicLong> counters = new ConcurrentHashMap<>();

    @Override
    public String allocate(UUID tenantId, String documentType, LocalDate docDate) {
        if (!SampleVoucher.DOCUMENT_TYPE.equals(documentType)) {
            throw new BusinessException(
                    DocumentErrorCode.NUMBERING_UNAVAILABLE,
                    "Loại chứng từ " + documentType + " chưa có quy tắc đánh số trong ứng dụng đo tải.");
        }
        long next = counters.computeIfAbsent(
                        new Counter(tenantId, documentType, docDate.getYear()), key -> new AtomicLong())
                .incrementAndGet();
        return "SV-" + docDate.getYear() + "-" + runTag + "-" + String.format("%06d", next);
    }
}
