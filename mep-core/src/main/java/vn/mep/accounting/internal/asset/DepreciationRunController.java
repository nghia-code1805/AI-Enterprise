package vn.mep.accounting.internal.asset;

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
 * Chứng từ chạy khấu hao ACC-DEP ({@code /api/depreciation-runs}, ADR 0038). Quyền kiểm ở {@link DepreciationRunService}; tính lại,
 * xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(DepreciationRunController.BASE_PATH)
public class DepreciationRunController {

    static final String BASE_PATH = "/api/depreciation-runs";

    private final DepreciationRunService service;

    DepreciationRunController(DepreciationRunService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có (không kèm dòng). */
    @GetMapping
    public PageResult<DepreciationRunSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
                .map(DepreciationRunController::summary);
    }

    /** Lập chứng từ nháp cho một tháng, hệ thống tính dòng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<DepreciationRunView> create(@Valid @RequestBody DepreciationRunCreateRequest request) {
        DepreciationRun run = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.month(),
                request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + run.requireId()))
                .eTag(ETags.of(run))
                .body(view(run));
    }

    @GetMapping("/{id}")
    public ResponseEntity<DepreciationRunView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Tính lại dòng của chứng từ nháp theo thẻ hiện tại. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<DepreciationRunView> recalculate(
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
    public ResponseEntity<DepreciationRunView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable DepreciationRunCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, cộng hao mòn vào thẻ, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<DepreciationRunView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable DepreciationRunApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<DepreciationRunView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable DepreciationRunCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<DepreciationRunView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable DepreciationRunReverseRequest request) {
        DepreciationRun reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ResponseEntity<DepreciationRunView> withETag(DepreciationRun run) {
        return ResponseEntity.ok().eTag(ETags.of(run)).body(view(run));
    }

    private static DepreciationRunSummaryView summary(DepreciationRun run) {
        return new DepreciationRunSummaryView(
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

    private static DepreciationRunView view(DepreciationRun run) {
        return new DepreciationRunView(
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
                        .map(line -> new DepreciationRunLineView(
                                line.getLineNo(),
                                line.getFixedAssetId(),
                                line.getAmount(),
                                line.getAccumulatedBefore(),
                                line.getExpenseAccount(),
                                line.getAccumulatedAccount(),
                                line.getOrgUnitId()))
                        .toList(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    /** Thân lập chứng từ: pháp nhân lập và tháng cần khấu hao. */
    public record DepreciationRunCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2000) @Max(2999) int year,
            @Min(1) @Max(12) int month,
            @Nullable @Size(max = 1000) String description) {}

    public record DepreciationRunCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record DepreciationRunApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày và diễn giải của phiếu đảo (mặc định hôm nay và "Đảo chứng từ khấu hao …"). */
    public record DepreciationRunReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description) {}

    public record DepreciationRunSummaryView(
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

    public record DepreciationRunLineView(
            int lineNo,
            UUID fixedAssetId,
            BigDecimal amount,
            BigDecimal accumulatedBefore,
            String expenseAccount,
            String accumulatedAccount,
            UUID orgUnitId) {}

    public record DepreciationRunView(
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
            List<DepreciationRunLineView> lines,
            long version) {}
}
