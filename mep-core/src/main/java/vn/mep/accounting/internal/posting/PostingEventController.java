package vn.mep.accounting.internal.posting;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Hàng đợi sự kiện hạch toán của kế toán ({@code /api/posting-events}, ADR 0033). Quyền kiểm ở {@link PostingEventService}; hạch
 * toán lại và bỏ qua cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/posting-events")
public class PostingEventController {

    private final PostingEventService service;
    private final JsonMapper json;

    PostingEventController(PostingEventService service, JsonMapper json) {
        this.service = service;
        this.json = json;
    }

    /** Sự kiện (không kèm nội dung), kèm lý do lỗi; {@code ?status=ERROR} là hàng đợi lỗi. */
    @GetMapping
    public PageResult<PostingEventSummaryView> listPostingEvents(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable PostingEventStatus status,
            @RequestParam(required = false) @Nullable @Pattern(regexp = PostingRuleController.EVENT_CODE)
                    String eventCode,
            @RequestParam(required = false) @Nullable UUID documentId,
            @SortableBy(
                            value = {"createdAt", "docDate", "eventCode"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        new PostingEventService.Filter(q, status, eventCode, documentId), pageQuery.toPageable()))
                .map(PostingEventController::summary);
    }

    /** Một sự kiện kèm nội dung đã chép. */
    @GetMapping("/{id}")
    public ResponseEntity<PostingEventView> getPostingEvent(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Hạch toán lại sự kiện lỗi: 200 kèm trạng thái mới ({@code POSTED}, hoặc {@code ERROR} với lý do mới). */
    @PostMapping("/{id}/retry")
    public ResponseEntity<PostingEventView> retryPostingEvent(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.retry(id, ETags.parseIfMatch(ifMatch)));
    }

    /** Bỏ qua sự kiện lỗi kèm lý do 10–500 ký tự. */
    @PostMapping("/{id}/ignore")
    public ResponseEntity<PostingEventView> ignorePostingEvent(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PostingEventIgnoreRequest request) {
        return withETag(service.ignore(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.reason()));
    }

    private ResponseEntity<PostingEventView> withETag(PostingEvent event) {
        return ResponseEntity.ok().eTag(ETags.of(event)).body(view(event));
    }

    private static PostingEventSummaryView summary(PostingEvent event) {
        return new PostingEventSummaryView(
                event.requireId(),
                event.getEventCode(),
                event.getStatus(),
                event.getDocumentType(),
                event.getDocumentId(),
                event.getDocNo(),
                event.getDocDate(),
                event.getErrorCode(),
                event.getErrorDetail(),
                event.getJournalEntryId(),
                event.getAttempts(),
                Objects.requireNonNull(event.getCreatedAt(), "createdAt"),
                Objects.requireNonNull(event.getVersion(), "version"));
    }

    private PostingEventView view(PostingEvent event) {
        return new PostingEventView(
                event.requireId(),
                event.getEventId(),
                event.getEventType(),
                event.getEventCode(),
                event.getStatus(),
                event.getDocumentType(),
                event.getDocumentId(),
                event.getDocNo(),
                event.getDocDate(),
                event.getErrorCode(),
                event.getErrorDetail(),
                event.getJournalEntryId(),
                event.getPostingRuleId(),
                event.getIgnoreReason(),
                event.getAttempts(),
                json.readTree(event.getPayload()),
                Objects.requireNonNull(event.getCreatedAt(), "createdAt"),
                Objects.requireNonNull(event.getVersion(), "version"));
    }

    /** Lý do bỏ qua (bắt buộc, 10–500 ký tự sau khi cắt khoảng trắng). */
    public record PostingEventIgnoreRequest(@Nullable String reason) {}

    public record PostingEventSummaryView(
            UUID id,
            String eventCode,
            PostingEventStatus status,
            @Nullable String documentType,
            @Nullable UUID documentId,
            @Nullable String docNo,
            @Nullable LocalDate docDate,
            @Nullable String errorCode,
            @Nullable String errorDetail,
            @Nullable UUID journalEntryId,
            int attempts,
            Instant createdAt,
            long version) {}

    public record PostingEventView(
            UUID id,
            UUID eventId,
            String eventType,
            String eventCode,
            PostingEventStatus status,
            @Nullable String documentType,
            @Nullable UUID documentId,
            @Nullable String docNo,
            @Nullable LocalDate docDate,
            @Nullable String errorCode,
            @Nullable String errorDetail,
            @Nullable UUID journalEntryId,
            @Nullable UUID postingRuleId,
            @Nullable String ignoreReason,
            int attempts,

            @Schema(
                    type = "object",
                    implementation = Object.class,
                    description = "Nội dung sự kiện đã chép (JSON của module nguồn; số tiền là chuỗi)")
            JsonNode payload,

            Instant createdAt,
            long version) {}
}
