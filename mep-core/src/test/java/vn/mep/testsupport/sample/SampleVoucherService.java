package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;

/**
 * Service mẫu cho khung chứng từ: mỗi bước vòng đời là một phương thức {@code @Transactional} nạp chứng từ rồi gọi
 * {@link DocumentLifecycle}, đúng như module nghiệp vụ thật. Có hai nhóm phương thức:
 * <ul>
 *   <li><b>luồng nghiệp vụ</b> ({@link #create(String, BigDecimal)}, {@link #changeAmount}, {@link #submit},
 *       {@link #approve(UUID, long)}, {@link #post}, {@link #get}): có {@code @PreAuthorize} theo mã quyền
 *       {@code tst.voucher:*}, báo thay đổi cho change feed ({@code PlatformApi.notifyChange}) và, khi duyệt đủ cấp, ghi sự kiện
 *       {@code tst.SampleVoucherApproved} vào outbox ({@code PlatformApi.publish}) trong cùng transaction. Cổng M5
 *       ({@code DocumentFlowGateIT}) đi hết luồng này qua HTTP và worker;</li>
 *   <li><b>thao tác trần</b> ({@code create} bốn tham số, {@code approve(UUID)}, {@code returnToDraft}, {@code markPosted},
 *       {@code editLine}, {@code addLine}, {@code delete}): không kiểm quyền, không outbox, để {@code DocumentLifecycleIT} dựng
 *       trạng thái và kiểm riêng từng quy tắc của khung chứng từ.</li>
 * </ul>
 * Nạp trong cấu hình dùng chung của test tích hợp.
 */
@TestComponent
@Service
public class SampleVoucherService {

    /** Loại sự kiện ghi vào outbox khi chứng từ mẫu được duyệt đủ cấp. */
    public static final String EVENT_TYPE = "tst.SampleVoucherApproved";

    /** Loại đối tượng của sự kiện outbox và topic của change feed. */
    public static final String AGGREGATE_TYPE = "tst.sample_voucher";

    /** Đơn vị lập chứng từ của luồng nghiệp vụ (id giả; chưa có {@code md.org_unit} ở M5). */
    public static final UUID ORG_UNIT = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");

    /** Thời gian tối đa chờ ở hàng rào của {@link #pauseApprovalsAfterVersionCheck}. */
    public static final long BARRIER_TIMEOUT_SECONDS = 10;

    private final SampleVoucherRepository repository;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;
    private final Clock clock;

    /** Công tắc "ném lỗi sau khi ghi sự kiện" của {@link #approve(UUID, long)}, để thử rollback cả sự kiện lẫn change feed. */
    private final AtomicBoolean failAfterPublish = new AtomicBoolean();

    /** Hàng rào đặt sau bước kiểm {@code If-Match} của {@link #approve(UUID, long)} (xem {@link #pauseApprovalsAfterVersionCheck}). */
    private final AtomicReference<@Nullable CyclicBarrier> afterVersionCheck = new AtomicReference<>();

    public SampleVoucherService(
            SampleVoucherRepository repository, DocumentLifecycle lifecycle, PlatformApi platform, Clock clock) {
        this.repository = repository;
        this.lifecycle = lifecycle;
        this.platform = platform;
        this.clock = clock;
    }

    /**
     * Bật hoặc tắt việc {@link #approve(UUID, long)} ném {@link IllegalStateException} ngay sau khi ghi sự kiện outbox và
     * change feed: lỗi đó (500) phải rollback cả chứng từ, sự kiện lẫn thay đổi. Bean dùng chung cả lượt chạy nên test bật phải
     * tắt lại ở {@code finally} và ở {@code @AfterEach}.
     */
    public void failAfterPublish(boolean enabled) {
        failAfterPublish.set(enabled);
    }

    /**
     * Đặt (hoặc gỡ, khi {@code null}) một hàng rào chặn mọi lần {@link #approve(UUID, long)} <b>sau</b> khi qua bước kiểm
     * {@code ETags.requireVersion} và <b>trước</b> khi duyệt và {@code saveAndFlush}: hai người duyệt cùng {@code If-Match}
     * đều phải qua bước kiểm phiên bản (cùng thấy phiên bản cũ) rồi mới cùng đi tiếp, nên người thua chắc chắn bị chặn ở khóa
     * lạc quan của câu {@code UPDATE ... WHERE version = ?} chứ không ở bước kiểm {@code ETag} (nơi nó dừng nếu nạp chứng từ
     * sau khi người kia đã commit). Chờ hàng rào có hạn ({@value #BARRIER_TIMEOUT_SECONDS} giây): một bên không tới được (lỗi
     * sớm) thì bên kia nhận lỗi rõ ràng thay vì treo. Bean dùng chung cả lượt chạy nên test đặt phải gỡ ở {@code finally} và
     * ở {@code @AfterEach}.
     */
    public void pauseApprovalsAfterVersionCheck(@Nullable CyclicBarrier barrier) {
        afterVersionCheck.set(barrier);
    }

    private void awaitAfterVersionCheck() {
        CyclicBarrier barrier = afterVersionCheck.get();
        if (barrier == null) {
            return;
        }
        try {
            barrier.await(BARRIER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Bị ngắt khi chờ hàng rào của test.", e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException("Hàng rào của test hỏng hoặc quá hạn: bên kia không tới được.", e);
        }
    }

    /** Tạo chứng từ nháp của tenant hiện tại (tenant lấy từ {@code TenantContext}); {@code saveAndFlush} để có {@code version}. */
    @Transactional
    public SampleVoucher create(UUID orgUnitId, LocalDate docDate, String code, BigDecimal amount) {
        return repository.saveAndFlush(new SampleVoucher(orgUnitId, docDate, code, amount));
    }

    /**
     * Tạo chứng từ nháp của tenant hiện tại, ngày chứng từ là hôm nay theo bean {@code Clock}, đơn vị là {@link #ORG_UNIT};
     * báo change feed. {@code saveAndFlush} để {@code POST} trả được {@code version} (ADR 0014).
     */
    @PreAuthorize("hasAuthority('tst.voucher:create')")
    @Transactional
    public SampleVoucher create(String code, BigDecimal amount) {
        SampleVoucher voucher =
                repository.saveAndFlush(new SampleVoucher(ORG_UNIT, LocalDate.now(clock), code, amount));
        platform.notifyChange(AGGREGATE_TYPE, voucher.requireId());
        return voucher;
    }

    @PreAuthorize("hasAuthority('tst.voucher:read')")
    @Transactional(readOnly = true)
    public SampleVoucher get(UUID id) {
        return find(id);
    }

    /**
     * Đổi số tiền nếu chứng từ vẫn ở phiên bản {@code expectedVersion}; chỉ chứng từ nháp sửa được ({@code requireDraft}:
     * chứng từ khác ra {@code DOCUMENT_INVALID_STATE}).
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT} khi phiên bản đã đổi, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('tst.voucher:update')")
    @Transactional
    public SampleVoucher changeAmount(UUID id, long expectedVersion, BigDecimal amount) {
        SampleVoucher voucher = find(id);
        ETags.requireVersion(voucher, expectedVersion);
        voucher.changeAmount(amount);
        SampleVoucher saved = repository.saveAndFlush(voucher);
        platform.notifyChange(AGGREGATE_TYPE, id);
        return saved;
    }

    /**
     * Gửi duyệt chứng từ nháp. {@code flush} để {@code version} mới có ngay khi {@code POST} dựng phản hồi (transaction bao
     * request của {@code Idempotency-Key} chỉ commit sau đó, ADR 0014), rồi báo change feed.
     */
    @PreAuthorize("hasAuthority('tst.voucher:create')")
    @Transactional
    public DocumentStatus submit(UUID id) {
        return submit(id, null);
    }

    /** Như {@link #submit(UUID)}, kèm ý kiến của người trình (tùy chọn). */
    @PreAuthorize("hasAuthority('tst.voucher:create')")
    @Transactional
    public DocumentStatus submit(UUID id, @Nullable String comment) {
        SampleVoucher voucher = find(id);
        DocumentStatus status = lifecycle.submit(voucher, comment);
        repository.flush();
        platform.notifyChange(AGGREGATE_TYPE, id);
        return status;
    }

    /**
     * Duyệt chứng từ đang chờ nếu nó vẫn ở phiên bản {@code expectedVersion}. Luồng duyệt một cấp nên duyệt xong là
     * {@code APPROVED}: chứng từ được cấp số, rồi trong cùng transaction ghi sự kiện {@code tst.SampleVoucherApproved} vào
     * outbox và báo change feed. {@code saveAndFlush} đứng <b>trước</b> khi ghi sự kiện: hai người duyệt đồng thời cùng
     * {@code If-Match}, người đến sau chờ khóa dòng ở câu {@code UPDATE ... WHERE version = ?} rồi nhận {@code CONFLICT}
     * (409) mà chưa kịp ghi sự kiện nào.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE},
     *     {@code SELF_APPROVAL}
     */
    @PreAuthorize("hasAuthority('tst.voucher:approve')")
    @Transactional
    public SampleVoucher approve(UUID id, long expectedVersion) {
        return approve(id, expectedVersion, null);
    }

    /** Như {@link #approve(UUID, long)}, kèm ý kiến của người duyệt (tùy chọn). */
    @PreAuthorize("hasAuthority('tst.voucher:approve')")
    @Transactional
    public SampleVoucher approve(UUID id, long expectedVersion, @Nullable String comment) {
        SampleVoucher voucher = find(id);
        ETags.requireVersion(voucher, expectedVersion);
        awaitAfterVersionCheck();
        DocumentStatus status = lifecycle.approve(voucher, comment, null);
        SampleVoucher saved = repository.saveAndFlush(voucher);
        platform.notifyChange(AGGREGATE_TYPE, id);
        if (status == DocumentStatus.APPROVED) {
            platform.publish(
                    EVENT_TYPE,
                    AGGREGATE_TYPE,
                    id,
                    new SampleVoucherApproved(id, Objects.requireNonNull(saved.getDocNo()), saved.getAmount()));
        }
        if (failAfterPublish.get()) {
            throw new IllegalStateException("Lỗi có chủ ý sau khi ghi sự kiện, để thử rollback.");
        }
        return saved;
    }

    /**
     * Ghi sổ chứng từ đã duyệt ({@code markPosted}: mã băm nội dung) rồi báo change feed. Handler outbox của worker gọi hàm này
     * dưới danh tính hệ thống; chạy lại với chứng từ đã ghi sổ là không làm gì (handler phải chịu được chạy lại, ADR 0017).
     */
    @PreAuthorize("hasAuthority('tst.voucher:post')")
    @Transactional
    public DocumentStatus post(UUID id) {
        SampleVoucher voucher = find(id);
        if (voucher.getStatus() == DocumentStatus.POSTED) {
            return DocumentStatus.POSTED;
        }
        DocumentStatus status = lifecycle.markPosted(voucher);
        repository.flush();
        platform.notifyChange(AGGREGATE_TYPE, id);
        return status;
    }

    /** Duyệt không kiểm phiên bản và không ghi outbox: dành cho test chỉ kiểm khung chứng từ ({@code DocumentLifecycleIT}). */
    @Transactional
    public DocumentStatus approve(UUID id) {
        return lifecycle.approve(find(id));
    }

    /** Nạp chứng từ bằng khóa tăng phiên bản (như khi sửa dòng) mà không đổi gì: chỉ {@code version} của gốc tăng. */
    @Transactional
    public void lockOnly(UUID id) {
        SampleVoucher locked = repository.findForLineEdit(id).orElseThrow(() -> notFound(id));
        Objects.requireNonNull(locked.getVersion(), "version");
    }

    /** Thêm hai dòng trong một transaction: lịch sử chỉ ghi một lần sửa cho người này. */
    @Transactional
    public SampleVoucher addTwoLines(UUID id, long expectedVersion) {
        SampleVoucher voucher = repository.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(voucher, expectedVersion + 1);
        voucher.addLine(1, BigDecimal.ONE, new BigDecimal("1000"));
        voucher.addLine(2, BigDecimal.ONE, new BigDecimal("2000"));
        return repository.saveAndFlush(voucher);
    }

    /** Thêm một dòng rồi ném lỗi sau khi flush: transaction rollback, lịch sử không có dòng sửa nào. */
    @Transactional
    public void addLineThenFail(UUID id, long expectedVersion) {
        SampleVoucher voucher = repository.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(voucher, expectedVersion + 1);
        voucher.addLine(1, BigDecimal.ONE, new BigDecimal("1000"));
        repository.saveAndFlush(voucher);
        throw new IllegalStateException("Lỗi cố ý của test sau khi đã flush dòng mới.");
    }

    /** Duyệt kèm xin dùng ngoại lệ tách nhiệm (ADR 0022), không kiểm phiên bản và không ghi outbox. */
    @Transactional
    public DocumentStatus approve(UUID id, String exceptionReason) {
        return lifecycle.approve(find(id), null, exceptionReason);
    }

    /** Duyệt kèm ý kiến và (tùy chọn) lý do ngoại lệ tách nhiệm, không kiểm phiên bản và không ghi outbox. */
    @Transactional
    public DocumentStatus approve(UUID id, @Nullable String comment, @Nullable String exceptionReason) {
        return lifecycle.approve(find(id), comment, exceptionReason);
    }

    @Transactional
    public DocumentStatus returnToDraft(UUID id) {
        return lifecycle.returnToDraft(find(id), "Cần sửa lại số tiền");
    }

    /** Trả về nháp kèm ý kiến (bắt buộc), không kiểm quyền: dành cho test của khung chứng từ. */
    @Transactional
    public DocumentStatus returnToDraft(UUID id, @Nullable String comment) {
        return lifecycle.returnToDraft(find(id), comment);
    }

    /** Trả về nháp theo luồng nghiệp vụ: kiểm quyền duyệt, đọc {@code If-Match}, báo change feed. */
    @PreAuthorize("hasAuthority('tst.voucher:approve')")
    @Transactional
    public SampleVoucher returnVoucher(UUID id, long expectedVersion, @Nullable String comment) {
        SampleVoucher voucher = find(id);
        ETags.requireVersion(voucher, expectedVersion);
        lifecycle.returnToDraft(voucher, comment);
        SampleVoucher saved = repository.saveAndFlush(voucher);
        platform.notifyChange(AGGREGATE_TYPE, id);
        return saved;
    }

    /** Lịch sử của chứng từ (sửa, trình, trả về, duyệt), kiểm quyền đọc. */
    @PreAuthorize("hasAuthority('tst.voucher:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Lịch sử không kiểm quyền, cho test của khung chứng từ. */
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> historyOf(UUID id) {
        return lifecycle.history(find(id));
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
