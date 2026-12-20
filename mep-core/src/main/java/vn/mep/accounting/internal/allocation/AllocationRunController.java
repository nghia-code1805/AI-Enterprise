package vn.mep.accounting.internal.allocation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Chứng từ chạy phân bổ ACC-ALLOC ({@code /api/allocation-runs}, ADR 0039). Quyền kiểm ở {@link AllocationRunService}; tính lại,
 * xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(AllocationRunController.BASE_PATH)
public class AllocationRunController {

    static final String BASE_PATH = "/api/allocation-runs";

    private final AllocationRunService service;

    AllocationRunController(AllocationRunService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có (không kèm dòng). */
    @GetMapping
    public PageResult<AllocationRunSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
                .map(AllocationRunController::summary);
    }

    /** Lập chứng từ nháp cho một tháng, hệ thống tính dòng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<AllocationRunView> create(@Valid @RequestBody AllocationRunCreateRequest request) {
        AllocationRun run = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.month(),
                request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + run.requireId()))
                .eTag(ETags.of(run))
                .body(view(run));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AllocationRunView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Tính lại dòng của chứng từ nháp theo thẻ hiện tại. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<AllocationRunView> recalculate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.recalculate(id, ETags.parseIfMatch(ifMatch)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<AllocationRunView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable AllocationRunCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, cộng số đã phân bổ vào thẻ, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<AllocationRunView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable AllocationRunApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<AllocationRunView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable AllocationRunCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<AllocationRunView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable AllocationRunReverseRequest request) {
        AllocationRun reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ResponseEntity<AllocationRunView> withETag(AllocationRun run) {
        return ResponseEntity.ok().eTag(ETags.of(run)).body(view(run));
    }

    private static AllocationRunSummaryView summary(AllocationRun run) {
        return new AllocationRunSummaryView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getPeriodYear(),
                run.getPeriodMonth(),
                run.getTotalAmount(),
                run.getDescription(),
                run.getReversalOfId(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    private static AllocationRunView view(AllocationRun run) {
        return new AllocationRunView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getPeriodYear(),
                run.getPeriodMonth(),
                run.getTotalAmount(),
                run.getDescription(),
                run.getReversalOfId(),
                run.sortedLines().stream()
                        .map(line -> new AllocationRunLineView(
                                line.getLineNo(),
                                line.getDeferredExpenseId(),
                                line.getAmount(),
                                line.getAllocatedBefore(),
                                line.getExpenseAccount(),
                                line.getDeferredAccount(),
                                line.getOrgUnitId()))
                        .toList(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    /** Thân lập chứng từ: pháp nhân lập và tháng cần phân bổ. */
    public record AllocationRunCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2000) @Max(2999) int year,
            @Min(1) @Max(12) int month,
            @Nullable @Size(max = 1000) String description) {}

    public record AllocationRunCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record AllocationRunApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày và diễn giải của phiếu đảo (mặc định hôm nay và "Đảo chứng từ phân bổ …"). */
    public record AllocationRunReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description) {}

    public record AllocationRunSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int periodYear,
            int periodMonth,
            BigDecimal totalAmount,
            String description,
            @Nullable UUID reversalOfId,
            long version) {}

    public record AllocationRunLineView(
            int lineNo,
            UUID deferredExpenseId,
            BigDecimal amount,
            BigDecimal allocatedBefore,
            String expenseAccount,
            String deferredAccount,
            UUID orgUnitId) {}

    public record AllocationRunView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int periodYear,
            int periodMonth,
            BigDecimal totalAmount,
            String description,
            @Nullable UUID reversalOfId,
            List<AllocationRunLineView> lines,
            long version) {}
}
