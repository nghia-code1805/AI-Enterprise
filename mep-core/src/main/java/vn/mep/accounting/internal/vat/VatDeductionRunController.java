package vn.mep.accounting.internal.vat;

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
 * Chứng từ khấu trừ thuế GTGT ACC-VAT ({@code /api/vat-deduction-runs}, ADR 0040). Quyền kiểm ở {@link VatDeductionRunService}; tính lại,
 * xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(VatDeductionRunController.BASE_PATH)
public class VatDeductionRunController {

    static final String BASE_PATH = "/api/vat-deduction-runs";

    private final VatDeductionRunService service;

    VatDeductionRunController(VatDeductionRunService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có (không kèm dòng). */
    @GetMapping
    public PageResult<VatDeductionRunSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
                .map(VatDeductionRunController::summary);
    }

    /** Lập chứng từ nháp cho một tháng, hệ thống tính dòng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<VatDeductionRunView> create(@Valid @RequestBody VatDeductionRunCreateRequest request) {
        VatDeductionRun run = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.month(),
                request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + run.requireId()))
                .eTag(ETags.of(run))
                .body(view(run));
    }

    @GetMapping("/{id}")
    public ResponseEntity<VatDeductionRunView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Tính lại dòng của chứng từ nháp theo số dư sổ cái hiện tại. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<VatDeductionRunView> recalculate(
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
    public ResponseEntity<VatDeductionRunView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable VatDeductionRunCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<VatDeductionRunView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable VatDeductionRunApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<VatDeductionRunView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable VatDeductionRunCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<VatDeductionRunView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable VatDeductionRunReverseRequest request) {
        VatDeductionRun reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ResponseEntity<VatDeductionRunView> withETag(VatDeductionRun run) {
        return ResponseEntity.ok().eTag(ETags.of(run)).body(view(run));
    }

    private static VatDeductionRunSummaryView summary(VatDeductionRun run) {
        return new VatDeductionRunSummaryView(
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

    private static VatDeductionRunView view(VatDeductionRun run) {
        return new VatDeductionRunView(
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
                        .map(line -> new VatDeductionRunLineView(
                                line.getLineNo(), line.getOutputAccount(), line.getInputAccount(), line.getAmount()))
                        .toList(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    /** Thân lập chứng từ: pháp nhân lập và tháng cần khấu trừ. */
    public record VatDeductionRunCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2000) @Max(2999) int year,
            @Min(1) @Max(12) int month,
            @Nullable @Size(max = 1000) String description) {}

    public record VatDeductionRunCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record VatDeductionRunApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày và diễn giải của phiếu đảo (mặc định hôm nay và "Đảo chứng từ khấu trừ thuế GTGT …"). */
    public record VatDeductionRunReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description) {}

    public record VatDeductionRunSummaryView(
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

    public record VatDeductionRunLineView(int lineNo, String outputAccount, String inputAccount, BigDecimal amount) {}

    public record VatDeductionRunView(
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
            List<VatDeductionRunLineView> lines,
            long version) {}
}
