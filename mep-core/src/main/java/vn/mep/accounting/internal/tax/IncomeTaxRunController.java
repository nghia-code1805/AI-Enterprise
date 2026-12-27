package vn.mep.accounting.internal.tax;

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
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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

/** Chứng từ thuế thu nhập doanh nghiệp ({@code /api/income-tax-runs}, ADR 0071). Sửa, tính lại, xóa, duyệt và trả về cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping(IncomeTaxRunController.BASE_PATH)
public class IncomeTaxRunController {

    static final String BASE_PATH = "/api/income-tax-runs";

    private static final IncomeTaxRunContentRequest NOTHING_SENT =
            new IncomeTaxRunContentRequest(null, null, null, null, null, null, null, null, null, null, null, null);

    private final IncomeTaxRunService service;
    private final IncomeTaxSummaryService summaries;

    IncomeTaxRunController(IncomeTaxRunService service, IncomeTaxSummaryService summaries) {
        this.service = service;
        this.summaries = summaries;
    }

    /** Chứng từ của năm {@code year}, không kèm dòng và cảnh báo. */
    @GetMapping
    public PageResult<IncomeTaxRunSummaryView> list(
            @RequestParam int year,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docNo", "docDate", "createdAt"},
                            defaultSort = "createdAt,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(year, status, pageQuery.toPageable())).map(IncomeTaxRunController::summary);
    }

    /** Thuế đã ghi, đã nộp từng quý, mức tạm nộp tối thiểu và lỗ còn được chuyển của một năm. */
    @GetMapping("/summary")
    public IncomeTaxSummary yearSummary(@RequestParam int year) {
        return summaries.summary(year);
    }

    /** Lập chứng từ nháp. Phần không gửi chép từ chứng từ trước trong năm; chưa có thì dùng thuế suất gợi ý và số 0. */
    @PostMapping
    public ResponseEntity<IncomeTaxRunView> create(@Valid @RequestBody IncomeTaxRunCreateRequest request) {
        IncomeTaxRunContentRequest content = request.content() == null ? NOTHING_SENT : request.content();
        return created(service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.quarter(),
                header(content),
                inputs(content)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<IncomeTaxRunView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Thay cả phần nhập tay và lấy lại số từ sổ. Phần không gửi về mặc định: không có dòng, số 0, thuế suất gợi ý. */
    @PutMapping("/{id}")
    public ResponseEntity<IncomeTaxRunView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody IncomeTaxRunContentRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), header(request), inputs(request)));
    }

    @PostMapping("/{id}/recalculate")
    public ResponseEntity<IncomeTaxRunView> recalculate(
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
    public ResponseEntity<IncomeTaxRunView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable IncomeTaxRunCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<IncomeTaxRunView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable IncomeTaxRunApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<IncomeTaxRunView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable IncomeTaxRunCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ ghi sổ sau cùng trong năm, cùng ngày với chứng từ gốc. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<IncomeTaxRunView> reverse(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable IncomeTaxRunReverseRequest request) {
        return created(service.reverse(id, request == null ? null : request.description()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static IncomeTaxRunService.Header header(IncomeTaxRunContentRequest request) {
        return new IncomeTaxRunService.Header(
                request.expenseAccount(), request.payableAccount(), request.description());
    }

    private static IncomeTaxInputs inputs(IncomeTaxRunContentRequest request) {
        List<IncomeTaxRunItemRequest> items = request.items();
        return new IncomeTaxInputs(
                items == null
                        ? null
                        : items.stream()
                                .map(item -> new IncomeTax.Item(
                                        Objects.requireNonNull(item.kind(), "kind"),
                                        item.lossYear(),
                                        item.description(),
                                        Objects.requireNonNull(item.amount(), "amount")))
                                .toList(),
                request.priorProfit(),
                request.priorProfitReason(),
                request.taxRate(),
                request.rateReason(),
                request.reductionPercent(),
                request.reductionReason(),
                request.bookedOutside(),
                request.bookedOutsideReason());
    }

    private static ResponseEntity<IncomeTaxRunView> created(IncomeTaxRunService.Loaded loaded) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + loaded.run().requireId()))
                .eTag(ETags.of(loaded.run()))
                .body(view(loaded));
    }

    private static ResponseEntity<IncomeTaxRunView> withETag(IncomeTaxRunService.Loaded loaded) {
        return ResponseEntity.ok().eTag(ETags.of(loaded.run())).body(view(loaded));
    }

    private static IncomeTaxRunSummaryView summary(IncomeTaxRun run) {
        return new IncomeTaxRunSummaryView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getFiscalYear(),
                run.getQuarter(),
                run.getCumulativeTax(),
                run.getAmount(),
                run.getDescription(),
                run.getReversalOfId(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    private static IncomeTaxRunView view(IncomeTaxRunService.Loaded loaded) {
        IncomeTaxRun run = loaded.run();
        IncomeTax.Inputs inputs = run.inputs();
        IncomeTax.Ledger ledger = run.ledger();
        return new IncomeTaxRunView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getFiscalYear(),
                run.getQuarter(),
                run.getExpenseAccount(),
                run.getPayableAccount(),
                ledger.profit(),
                inputs.priorProfit(),
                inputs.priorProfitReason(),
                run.sortedItems().stream()
                        .map(item -> {
                            IncomeTax.Item content = item.content();
                            return new IncomeTaxRunItemView(
                                    item.getLineNo(),
                                    content.kind(),
                                    content.lossYear(),
                                    content.description(),
                                    content.amount());
                        })
                        .toList(),
                run.getIncomeBeforeLoss(),
                run.getLossUsed(),
                run.getTaxableIncome(),
                ledger.previousRevenue(),
                plain(ledger.suggestedRate()),
                Objects.requireNonNull(plain(inputs.taxRate())),
                inputs.rateReason(),
                Objects.requireNonNull(plain(inputs.reductionPercent())),
                inputs.reductionReason(),
                run.getCumulativeTax(),
                ledger.bookedTax(),
                inputs.bookedOutside(),
                inputs.bookedOutsideReason(),
                ledger.outsideExpense(),
                run.getAmount(),
                run.getDescription(),
                run.getReversalOfId(),
                loaded.warnings(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    /** Phần trăm không kèm số 0 thừa. */
    private static @Nullable BigDecimal plain(@Nullable BigDecimal percent) {
        return percent == null ? null : percent.stripTrailingZeros();
    }

    /** {@code quarter} trống là chứng từ năm; phần nào của {@code content} không gửi thì chép từ chứng từ trước trong năm. */
    public record IncomeTaxRunCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2001) @Max(2999) int year,
            @Nullable @Min(1) @Max(4) Integer quarter,
            @Nullable @Valid IncomeTaxRunContentRequest content) {}

    /**
     * Phần kế toán nhập; mọi số lũy kế từ đầu năm.
     *
     * @param priorProfit      lợi nhuận trước ngày chuyển đổi, chỉ khi bắt đầu dùng hệ thống giữa năm
     * @param taxRate          thuế suất phần trăm; khác mức gợi ý thì kèm {@code rateReason}
     * @param reductionPercent phần trăm được giảm trên số thuế
     * @param bookedOutside    thuế của năm nay đã ghi 82111 bằng phiếu kế toán
     */
    public record IncomeTaxRunContentRequest(
            @Nullable @Size(max = 20) String expenseAccount,
            @Nullable @Size(max = 20) String payableAccount,
            @Nullable @Size(max = 1000) String description,
            @Nullable @Size(max = 200) List<@NotNull @Valid IncomeTaxRunItemRequest> items,
            @Nullable BigDecimal priorProfit,
            @Nullable String priorProfitReason,
            @Nullable BigDecimal taxRate,
            @Nullable String rateReason,
            @Nullable BigDecimal reductionPercent,
            @Nullable String reductionReason,
            @Nullable BigDecimal bookedOutside,
            @Nullable String bookedOutsideReason) {}

    /** Dòng điều chỉnh (kèm diễn giải) hoặc lỗ của một năm (kèm {@code lossYear}). */
    public record IncomeTaxRunItemRequest(
            @NotNull IncomeTaxItemKind kind,
            @Nullable Integer lossYear,
            @Nullable String description,
            @NotNull BigDecimal amount) {}

    public record IncomeTaxRunCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record IncomeTaxRunApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record IncomeTaxRunReverseRequest(
            @Nullable @Size(max = 1000) String description) {}

    public record IncomeTaxRunSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int fiscalYear,
            @Nullable Integer quarter,
            BigDecimal cumulativeTax,
            BigDecimal amount,
            String description,
            @Nullable UUID reversalOfId,
            long version) {}

    public record IncomeTaxRunItemView(
            int lineNo,
            IncomeTaxItemKind kind,
            @Nullable Integer lossYear,
            @Nullable String description,
            BigDecimal amount) {}

    /**
     * @param ledgerProfit   lợi nhuận trước thuế trên sổ, bằng chỉ tiêu 50 của B02 từ đầu năm
     * @param bookedTax      số các chứng từ thuế trong năm đã ghi sổ trước chứng từ này
     * @param outsideExpense phát sinh 82111 trong năm không thuộc chứng từ thuế nào
     * @param amount         số ghi kỳ này: dương là Nợ 82111 / Có 3334, âm là ngược lại; phiếu đảo mang số của chứng từ gốc và ghi ngược bên
     */
    public record IncomeTaxRunView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int fiscalYear,
            @Nullable Integer quarter,
            String expenseAccount,
            String payableAccount,
            BigDecimal ledgerProfit,
            BigDecimal priorProfit,
            @Nullable String priorProfitReason,
            List<IncomeTaxRunItemView> items,
            BigDecimal incomeBeforeLoss,
            BigDecimal lossUsed,
            BigDecimal taxableIncome,
            @Nullable BigDecimal previousRevenue,
            @Nullable BigDecimal suggestedRate,
            BigDecimal taxRate,
            @Nullable String rateReason,
            BigDecimal reductionPercent,
            @Nullable String reductionReason,
            BigDecimal cumulativeTax,
            BigDecimal bookedTax,
            BigDecimal bookedOutside,
            @Nullable String bookedOutsideReason,
            BigDecimal outsideExpense,
            BigDecimal amount,
            String description,
            @Nullable UUID reversalOfId,
            List<String> warnings,
            long version) {}
}
