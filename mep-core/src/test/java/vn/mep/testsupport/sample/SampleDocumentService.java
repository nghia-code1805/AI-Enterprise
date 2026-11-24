package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;

/**
 * Service mẫu cho test phân quyền: quyền kiểm bằng {@code @PreAuthorize} ở chính service (không ở controller), nên gọi
 * thẳng service không qua web vẫn bị chặn. Mọi phương thức mở transaction để {@code app.tenant_id} được đặt từ
 * {@code TenantContext}. Kiểm quyền chạy trước phần thân phương thức, nên người thiếu quyền không chạm dữ liệu
 * nghiệp vụ. Riêng với {@code POST}: bộ lọc {@code Idempotency-Key} đã mở transaction và lấy advisory lock (đọc
 * {@code plt.idempotency_record}) trước khi service kiểm quyền, nên người thiếu quyền vẫn chạm database ở mức đó, rồi
 * transaction bị hủy vì phản hồi 403 không phải 2xx nên không được lưu. Nạp bằng {@code @Import}.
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

    /** Một trang chứng từ có mã bắt đầu bằng {@code codePrefix} của tenant hiện tại. */
    @PreAuthorize("hasAuthority('tst.sample:read')")
    @Transactional(readOnly = true)
    public Page<SampleDocument> page(String codePrefix, Pageable pageable) {
        return repository.findByCodeStartingWith(codePrefix, pageable);
    }

    /** Tối đa {@code limit} chứng từ theo {@code id} tăng dần, bắt đầu sau {@code after} (null thì từ đầu). */
    @PreAuthorize("hasAuthority('tst.sample:read')")
    @Transactional(readOnly = true)
    public List<SampleDocument> feed(String codePrefix, @Nullable UUID after, Limit limit) {
        return after == null
                ? repository.findByCodeStartingWithOrderByIdAsc(codePrefix, limit)
                : repository.findByCodeStartingWithAndIdGreaterThanOrderByIdAsc(codePrefix, after, limit);
    }

    /**
     * Một chứng từ theo id của tenant hiện tại; chứng từ của tenant khác không thấy được (RLS) nên cũng là không tìm
     * thấy.
     *
     * @throws BusinessException {@code NOT_FOUND} khi không có chứng từ
     */
    @PreAuthorize("hasAuthority('tst.sample:read')")
    @Transactional(readOnly = true)
    public SampleDocument get(UUID id) {
        return find(id);
    }

    /**
     * Đổi mã chứng từ nếu nó vẫn ở phiên bản {@code expectedVersion} (ADR 0014). {@code saveAndFlush} để {@code UPDATE ...
     * WHERE version = ?} chạy ngay trong phương thức này: người thua cuộc đua nhận
     * {@code ObjectOptimisticLockingFailureException} (409) và {@code version} trả về là bản đã ghi, không phải bản
     * dự tính ở bộ nhớ.
     *
     * @throws BusinessException {@code NOT_FOUND} khi không có chứng từ, {@code CONFLICT} khi phiên bản đã đổi
     */
    @PreAuthorize("hasAuthority('tst.sample:update')")
    @Transactional
    public SampleDocument rename(UUID id, long expectedVersion, String code) {
        SampleDocument document = find(id);
        ETags.requireVersion(document, expectedVersion);
        document.rename(code);
        return repository.saveAndFlush(document);
    }

    /**
     * Gửi duyệt chứng từ nháp ({@code DRAFT} sang {@code PENDING_APPROVAL}) nếu nó vẫn ở phiên bản
     * {@code expectedVersion}. {@code saveAndFlush} là quy tắc của ADR 0014 cho {@code POST} trả {@code version} mới:
     * {@code POST} chạy trong transaction bao cả request của bộ lọc {@code Idempotency-Key}, nên không flush thì
     * {@code UPDATE} (và việc tăng {@code version}) chỉ chạy lúc bộ lọc commit, sau khi controller đã dựng {@code ETag}
     * từ phiên bản cũ.
     *
     * @throws BusinessException {@code NOT_FOUND} khi không có chứng từ, {@code CONFLICT} khi phiên bản đã đổi hoặc
     *     chứng từ không còn ở trạng thái nháp
     */
    @PreAuthorize("hasAuthority('tst.sample:update')")
    @Transactional
    public SampleDocument submit(UUID id, long expectedVersion) {
        SampleDocument document = find(id);
        ETags.requireVersion(document, expectedVersion);
        if (document.getStatus() != SampleStatus.DRAFT) {
            throw new BusinessException(
                    CommonErrorCode.CONFLICT,
                    "Chứng từ mẫu " + id + " không còn ở trạng thái nháp nên không gửi duyệt được");
        }
        document.changeStatus(SampleStatus.PENDING_APPROVAL);
        return repository.saveAndFlush(document);
    }

    private SampleDocument find(UUID id) {
        return repository
                .findById(id)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ mẫu " + id));
    }

    /** Tạo chứng từ nháp cho tenant hiện tại; tenant lấy từ {@code TenantContext}, không nhận từ tham số. */
    @PreAuthorize("hasAuthority('tst.sample:create')")
    @Transactional
    public SampleDocument create(String code) {
        return repository.save(new SampleDocument(code, BigDecimal.ZERO));
    }
}
