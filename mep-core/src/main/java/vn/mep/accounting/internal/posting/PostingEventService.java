package vn.mep.accounting.internal.posting;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TextSearch;

/**
 * Hàng đợi sự kiện hạch toán của kế toán ({@code /api/posting-events}, ADR 0033, mục 2): xem, hạch toán lại sự kiện lỗi sau khi đã
 * sửa nguyên nhân (quy tắc, tài khoản, kỳ), hoặc bỏ qua kèm lý do.
 */
@Service
public class PostingEventService {

    /** Độ dài lý do bỏ qua (sau khi cắt khoảng trắng). */
    static final int MIN_REASON = 10;

    static final int MAX_REASON = 500;

    private final PostingEventRepository events;
    private final PostingEngine engine;
    private final JsonMapper json;
    private final PlatformApi platform;

    PostingEventService(PostingEventRepository events, PostingEngine engine, JsonMapper json, PlatformApi platform) {
        this.events = events;
        this.engine = engine;
        this.json = json;
        this.platform = platform;
    }

    /** Điều kiện lọc sự kiện; trường trống là không lọc, {@code q} tìm trong số chứng từ và lý do lỗi. */
    public record Filter(
            @Nullable String q,
            @Nullable PostingEventStatus status,
            @Nullable String eventCode,
            @Nullable UUID documentId) {}

    @PreAuthorize("hasAuthority('accounting.posting-event:read')")
    @Transactional(readOnly = true)
    public Page<PostingEvent> page(Filter filter, Pageable pageable) {
        Specification<PostingEvent> matching = TextSearch.equal("status", filter.status());
        return events.findAll(
                matching.and(TextSearch.equal("eventCode", filter.eventCode()))
                        .and(TextSearch.equal("documentId", filter.documentId()))
                        .and(TextSearch.of(filter.q()).in("docNo", "errorDetail")),
                pageable);
    }

    @PreAuthorize("hasAuthority('accounting.posting-event:read')")
    @Transactional(readOnly = true)
    public PostingEvent get(UUID id) {
        return events.findById(id).orElseThrow(() -> notFound(id));
    }

    /**
     * Hạch toán lại một sự kiện lỗi. Lỗi nghiệp vụ lần này không phải lỗi của request: sự kiện ở lại {@code ERROR} với lý do mới và
     * phản hồi vẫn là 200 kèm trạng thái.
     *
     * @throws BusinessException {@code MEP-ACC-POSTING-EVENT-INVALID-STATE} khi sự kiện không ở {@code ERROR}
     */
    @PreAuthorize("hasAuthority('accounting.posting-event:post')")
    @Transactional
    public PostingEvent retry(UUID id, long expectedVersion) {
        PostingEvent row = events.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(row, expectedVersion);
        row.retrying();
        JsonNode payload = json.readTree(row.getPayload());
        engine.attempt(row, payload);
        PostingEvent saved = events.saveAndFlush(row);
        platform.notifyChange(PostingEngine.TOPIC, id);
        return saved;
    }

    /**
     * Bỏ qua một sự kiện lỗi: nghiệp vụ không bao giờ vào sổ, chứng từ nguồn ở lại {@code APPROVED}. Quyền nhạy cảm, cần đăng nhập
     * hai lớp.
     *
     * @throws BusinessException {@code MEP-API-VALIDATION} khi lý do ngắn hơn 10 hay dài hơn 500 ký tự;
     *     {@code MEP-ACC-POSTING-EVENT-INVALID-STATE} khi sự kiện không ở {@code ERROR}
     */
    @PreAuthorize("hasAuthority('accounting.posting-event:cancel')")
    @Transactional
    public PostingEvent ignore(UUID id, long expectedVersion, @Nullable String reason) {
        String trimmed = reason == null ? "" : reason.strip();
        if (trimmed.length() < MIN_REASON || trimmed.length() > MAX_REASON) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do bỏ qua từ " + MIN_REASON + " đến " + MAX_REASON + " ký tự.",
                    List.of(new FieldViolation("reason", "Từ " + MIN_REASON + " đến " + MAX_REASON + " ký tự.")));
        }
        PostingEvent row = events.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(row, expectedVersion);
        row.ignore(trimmed);
        PostingEvent saved = events.saveAndFlush(row);
        platform.notifyChange(PostingEngine.TOPIC, id);
        return saved;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy sự kiện hạch toán " + id);
    }
}
