package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;

/**
 * Service mẫu cho khung chứng từ: mỗi bước vòng đời là một phương thức {@code @Transactional} nạp chứng từ rồi gọi
 * {@link DocumentLifecycle} (module nghiệp vụ thật cũng làm đúng như vậy, thêm {@code @PreAuthorize} và ghi outbox qua
 * {@code PlatformApi.publish}); không kiểm quyền ở đây vì chỉ phục vụ test. Nạp trong cấu hình dùng chung của test tích hợp.
 */
@TestComponent
@Service
public class SampleVoucherService {

    private final SampleVoucherRepository repository;
    private final DocumentLifecycle lifecycle;

    public SampleVoucherService(SampleVoucherRepository repository, DocumentLifecycle lifecycle) {
        this.repository = repository;
        this.lifecycle = lifecycle;
    }

    /** Tạo chứng từ nháp của tenant hiện tại (tenant lấy từ {@code TenantContext}); {@code saveAndFlush} để có {@code version}. */
    @Transactional
    public SampleVoucher create(UUID orgUnitId, LocalDate docDate, String code, BigDecimal amount) {
        return repository.saveAndFlush(new SampleVoucher(orgUnitId, docDate, code, amount));
    }

    @Transactional(readOnly = true)
    public SampleVoucher get(UUID id) {
        return find(id);
    }

    @Transactional
    public DocumentStatus submit(UUID id) {
        return lifecycle.submit(find(id));
    }

    @Transactional
    public DocumentStatus approve(UUID id) {
        return lifecycle.approve(find(id));
    }

    @Transactional
    public DocumentStatus returnToDraft(UUID id) {
        return lifecycle.returnToDraft(find(id));
    }

    @Transactional
    public DocumentStatus markPosted(UUID id) {
        return lifecycle.markPosted(find(id));
    }

    /**
     * Sửa một dòng nếu chứng từ vẫn ở phiên bản {@code expectedVersion}. Nạp bằng {@code findForLineEdit}
     * ({@code PESSIMISTIC_FORCE_INCREMENT}): khóa gốc, tăng {@code version} của gốc và xếp hàng các lần sửa dòng đồng thời; lần
     * đến sau thấy {@code version} đã đổi nên nhận {@code CONFLICT} (409) thay vì deadlock (503).
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} khi không còn là nháp
     */
    @Transactional
    public SampleVoucher editLine(
            UUID id, long expectedVersion, int lineNo, BigDecimal quantity, BigDecimal unitPrice) {
        SampleVoucher voucher = repository.findForLineEdit(id).orElseThrow(() -> notFound(id));
        // findForLineEdit đã tăng version của gốc: so với bản chờ đã đọc cộng một lần tăng của chính lần nạp này.
        ETags.requireVersion(voucher, expectedVersion + 1);
        voucher.editLine(lineNo, quantity, unitPrice);
        return repository.saveAndFlush(voucher);
    }

    /**
     * Thêm một dòng nếu chứng từ vẫn ở phiên bản {@code expectedVersion}, cùng cách khóa và tăng {@code version} của gốc như
     * {@link #editLine}: thêm dòng không đổi cột nào của gốc nên không có khóa này thì {@code ETag} đứng yên.
     */
    @Transactional
    public SampleVoucher addLine(UUID id, long expectedVersion, int lineNo, BigDecimal quantity, BigDecimal unitPrice) {
        SampleVoucher voucher = repository.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(voucher, expectedVersion + 1);
        voucher.addLine(lineNo, quantity, unitPrice);
        return repository.saveAndFlush(voucher);
    }

    /** Xóa chứng từ nếu vẫn ở phiên bản {@code expectedVersion}; database chỉ cho xóa nháp (trigger {@code MEP01}). */
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SampleVoucher voucher = find(id);
        ETags.requireVersion(voucher, expectedVersion);
        repository.delete(voucher);
        repository.flush();
    }

    private SampleVoucher find(UUID id) {
        return repository.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ mẫu " + id);
    }
}
