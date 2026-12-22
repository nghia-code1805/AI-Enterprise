package vn.mep.accounting.internal.fx;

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
 * Chứng từ đánh giá lại số dư ngoại tệ ACC-FX ({@code /api/fx-revaluation-runs}, ADR 0041). Quyền kiểm ở {@link FxRevaluationRunService}; tính lại,
 * xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(FxRevaluationRunController.BASE_PATH)
public class FxRevaluationRunController {

    static final String BASE_PATH = "/api/fx-revaluation-runs";

    private final FxRevaluationRunService service;

    FxRevaluationRunController(FxRevaluationRunService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có (không kèm dòng). */
    @GetMapping
    public PageResult<FxRevaluationRunSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
                .map(FxRevaluationRunController::summary);
    }

    /** Lập chứng từ nháp cho một tháng, hệ thống tính dòng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<FxRevaluationRunView> create(@Valid @RequestBody FxRevaluationRunCreateRequest request) {
        FxRevaluationRun run = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.month(),
                request.differenceAccount(),
                request.gainAccount(),
                request.lossAccount(),
                request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + run.requireId()))
                .eTag(ETags.of(run))
                .body(view(run));
    }

    @GetMapping("/{id}")
    public ResponseEntity<FxRevaluationRunView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Tính lại dòng của chứng từ nháp theo số dư sổ cái hiện tại. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<FxRevaluationRunView> recalculate(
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
    public ResponseEntity<FxRevaluationRunView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable FxRevaluationRunCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<FxRevaluationRunView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable FxRevaluationRunApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<FxRevaluationRunView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable FxRevaluationRunCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<FxRevaluationRunView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable FxRevaluationRunReverseRequest request) {
        FxRevaluationRun reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ResponseEntity<FxRevaluationRunView> withETag(FxRevaluationRun run) {
        return ResponseEntity.ok().eTag(ETags.of(run)).body(view(run));
    }

    private static FxRevaluationRunSummaryView summary(FxRevaluationRun run) {
        return new FxRevaluationRunSummaryView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getPeriodYear(),
                run.getPeriodMonth(),
                run.getTotalGain(),
                run.getTotalLoss(),
                run.getDescription(),
                run.getReversalOfId(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    private static FxRevaluationRunView view(FxRevaluationRun run) {
        return new FxRevaluationRunView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getPeriodYear(),
                run.getPeriodMonth(),
                run.getDifferenceAccount(),
                run.getGainAccount(),
                run.getLossAccount(),
                run.getTotalGain(),
                run.getTotalLoss(),
                run.getDescription(),
                run.getReversalOfId(),
                run.sortedLines().stream()
                        .map(line -> new FxRevaluationRunLineView(
                                line.getLineNo(),
                                line.getAccountCode(),
                                line.getCurrency(),
                                line.getFxBalance(),
                                line.getBookAmount(),
                                line.getRateSeq(),
                                line.getRateDate(),
                                line.getBuyRate(),
                                line.getSellRate(),
                                line.getAppliedRate(),
                                line.getRevaluedAmount(),
                                line.getDifference()))
                        .toList(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    /**
     * Thân lập chứng từ: pháp nhân lập, tháng cần đánh giá lại và ba tài khoản của bút toán (bỏ trống là 413, 515, 635; chọn tài khoản
     * chi tiết thì số hiệu bắt đầu bằng số hiệu đó).
     */
    public record FxRevaluationRunCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2000) @Max(2999) int year,
            @Min(1) @Max(12) int month,
            @Nullable @Size(max = 20) String differenceAccount,
            @Nullable @Size(max = 20) String gainAccount,
            @Nullable @Size(max = 20) String lossAccount,
            @Nullable @Size(max = 1000) String description) {}

    public record FxRevaluationRunCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record FxRevaluationRunApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày (bỏ trống hoặc đúng ngày chứng từ gốc) và diễn giải của phiếu đảo (mặc định "Đảo chứng từ đánh giá lại ngoại tệ …"). */
    public record FxRevaluationRunReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description) {}

    public record FxRevaluationRunSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int periodYear,
            int periodMonth,
            BigDecimal totalGain,
            BigDecimal totalLoss,
            String description,
            @Nullable UUID reversalOfId,
            long version) {}

    /**
     * Một cặp (tài khoản, ngoại tệ) đã xét: số dư ngoại tệ và VND sổ sách (Nợ trừ Có), dòng tỷ giá đã dùng ({@code rateSeq},
     * {@code rateDate}, giá mua, giá bán, giá đã áp), VND đánh giá lại và chênh lệch (0 thì không sinh dòng bút toán).
     */
    public record FxRevaluationRunLineView(
            int lineNo,
            String accountCode,
            String currency,
            BigDecimal fxBalance,
            BigDecimal bookAmount,
            long rateSeq,
            LocalDate rateDate,
            BigDecimal buyRate,
            BigDecimal sellRate,
            BigDecimal appliedRate,
            BigDecimal revaluedAmount,
            BigDecimal difference) {}

    public record FxRevaluationRunView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int periodYear,
            int periodMonth,
            String differenceAccount,
            String gainAccount,
            String lossAccount,
            BigDecimal totalGain,
            BigDecimal totalLoss,
            String description,
            @Nullable UUID reversalOfId,
            List<FxRevaluationRunLineView> lines,
            long version) {}
}
