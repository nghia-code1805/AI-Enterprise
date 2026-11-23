package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service mẫu cho test phân quyền: quyền kiểm bằng {@code @PreAuthorize} ở chính service (không ở controller), nên gọi
 * thẳng service không qua web vẫn bị chặn. Cả hai phương thức mở transaction để {@code app.tenant_id} được đặt từ
 * {@code TenantContext}; việc kiểm quyền chạy trước transaction nên người thiếu quyền không chạm database. Nạp bằng
 * {@code @Import}.
 */
@TestComponent
@Service
public class SampleDocumentService {

    private final SampleDocumentRepository repository;

    public SampleDocumentService(SampleDocumentRepository repository) {
        this.repository = repository;
    }

    /** Chứng từ của tenant hiện tại (RLS lọc theo tenant của transaction). */
    @PreAuthorize("hasAuthority('tst.sample:read')")
    @Transactional
    public List<SampleDocument> list() {
        return repository.findAll();
    }

    /** Tạo chứng từ nháp cho tenant hiện tại; tenant lấy từ {@code TenantContext}, không nhận từ tham số. */
    @PreAuthorize("hasAuthority('tst.sample:create')")
    @Transactional
    public SampleDocument create(String code) {
        return repository.save(new SampleDocument(code, BigDecimal.ZERO));
    }
}
