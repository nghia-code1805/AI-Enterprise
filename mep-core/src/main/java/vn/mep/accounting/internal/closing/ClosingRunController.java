package vn.mep.accounting.internal.closing;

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
 * Chứng từ kết chuyển xác định kết quả kinh doanh ACC-CLOSE ({@code /api/closing-runs}, ADR 0042). Quyền kiểm ở {@link ClosingRunService}; tính lại,
 * xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(ClosingRunController.BASE_PATH)
public class ClosingRunController {

    static final String BASE_PATH = "/api/closing-runs";

    private final ClosingRunService service;

    ClosingRunController(ClosingRunService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có (không kèm dòng). */
    @GetMapping
    public PageResult<ClosingRunSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
                .map(ClosingRunController::summary);
    }

    /** Lập chứng từ nháp cho một tháng, hệ thống tính dòng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<ClosingRunView> create(@Valid @RequestBody ClosingRunCreateRequest request) {
        ClosingRun run = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.month(),
                request.revenueAccount(),
                request.resultAccount(),
                request.retainedAccount(),
                request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + run.requireId()))
                .eTag(ETags.of(run))
                .body(view(run));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ClosingRunView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Tính lại dòng của chứng từ nháp theo số dư sổ cái hiện tại. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<ClosingRunView> recalculate(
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
    public ResponseEntity<ClosingRunView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable ClosingRunCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<ClosingRunView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ClosingRunApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<ClosingRunView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ClosingRunCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<ClosingRunView> reverse(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable ClosingRunReverseRequest request) {
        ClosingRun reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ResponseEntity<ClosingRunView> withETag(ClosingRun run) {
        return ResponseEntity.ok().eTag(ETags.of(run)).body(view(run));
    }

    private static ClosingRunSummaryView summary(ClosingRun run) {
        return new ClosingRunSummaryView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getPeriodYear(),
                run.getPeriodMonth(),
                run.getNetResult(),
                run.getDescription(),
                run.getReversalOfId(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    private static ClosingRunView view(ClosingRun run) {
        return new ClosingRunView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getPeriodYear(),
                run.getPeriodMonth(),
                run.getRevenueAccount(),
                run.getResultAccount(),
                run.getRetainedAccount(),
                run.getNetResult(),
                run.getDescription(),
                run.getReversalOfId(),
                run.sortedLines().stream()
                        .map(line -> new ClosingRunLineView(
                                line.getLineNo(),
                                line.getStep().name(),
                                line.getAccountCode(),
                                line.getBalance(),
                                line.getAmount(),
                                line.getTargetAccount()))
                        .toList(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    /**
     * Thân lập chứng từ: pháp nhân lập, tháng cần kết chuyển và ba tài khoản nhận (bỏ trống là 511, 911, 4212; chọn tài khoản chi tiết
     * thì số hiệu bắt đầu bằng số hiệu đó).
     */
    public record ClosingRunCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2000) @Max(2999) int year,
            @Min(1) @Max(12) int month,
            @Nullable @Size(max = 20) String revenueAccount,
            @Nullable @Size(max = 20) String resultAccount,
            @Nullable @Size(max = 20) String retainedAccount,
            @Nullable @Size(max = 1000) String description) {}

    public record ClosingRunCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record ClosingRunApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày (bỏ trống hoặc đúng ngày chứng từ gốc) và diễn giải của phiếu đảo (mặc định "Đảo chứng từ kết chuyển …"). */
    public record ClosingRunReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description) {}

    public record ClosingRunSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int periodYear,
            int periodMonth,
            BigDecimal netResult,
            String description,
            @Nullable UUID reversalOfId,
            long version) {}

    /**
     * Một tài khoản được kết chuyển: bước ({@code DEDUCTION} 521 sang doanh thu, {@code RESULT} sang 911, {@code SUMMARY} 911 sang
     * 4212), số dư sổ cái lúc tính và số chuyển (Nợ trừ Có; số chuyển gồm phần các bước trước chuyển vào, 0 thì không sinh dòng bút
     * toán), tài khoản nhận.
     */
    public record ClosingRunLineView(
            int lineNo, String step, String accountCode, BigDecimal balance, BigDecimal amount, String targetAccount) {}

    public record ClosingRunView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int periodYear,
            int periodMonth,
            String revenueAccount,
            String resultAccount,
            String retainedAccount,
            BigDecimal netResult,
            String description,
            @Nullable UUID reversalOfId,
            List<ClosingRunLineView> lines,
            long version) {}
}
