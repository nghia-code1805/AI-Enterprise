package vn.mep.accounting.internal.disposal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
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

/** Chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ ({@code /api/asset-disposals}, ADR 0070). */
@RestController
@Profile("api")
@RequestMapping(AssetDisposalController.BASE_PATH)
public class AssetDisposalController {

    static final String BASE_PATH = "/api/asset-disposals";

    private final AssetDisposalService service;

    AssetDisposalController(AssetDisposalService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]} (không kèm dòng); {@code missingInvoice} lấy lần nhượng bán chưa gắn hóa đơn bán. */
    @GetMapping
    public PageResult<AssetDisposalSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable AssetDisposalKind kind,
            @RequestParam(defaultValue = "false") boolean missingInvoice,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new AssetDisposalService.Filter(q, status, orgUnitId, kind, missingInvoice),
                        pageQuery.toPageable()))
                .map(AssetDisposalController::summary);
    }

    /** Lập chứng từ nháp: người lập chọn thẻ, hệ thống tính số. */
    @PostMapping
    public ResponseEntity<AssetDisposalView> create(@Valid @RequestBody AssetDisposalRequest request) {
        return created(service.create(request.header(), request.selections()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AssetDisposalView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<AssetDisposalView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody AssetDisposalRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), request.header(), request.selections()));
    }

    /** Tính lại số của chứng từ nháp theo thẻ hiện tại. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<AssetDisposalView> recalculate(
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
    public ResponseEntity<AssetDisposalView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable AssetDisposalCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì cấp số, đóng thẻ, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<AssetDisposalView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable AssetDisposalApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<AssetDisposalView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable AssetDisposalCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<AssetDisposalView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable AssetDisposalReverseRequest request) {
        return created(service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.reason()));
    }

    /** Gắn hóa đơn bán hoặc hóa đơn chi phí thanh lý đã ghi sổ. */
    @PostMapping("/{id}/invoices")
    public ResponseEntity<AssetDisposalView> attachInvoice(
            @PathVariable UUID id, @Valid @RequestBody AssetDisposalInvoiceRequest request) {
        return withETag(
                service.attachInvoice(id, request.docType(), request.docNo().strip()));
    }

    /** Gỡ hóa đơn gắn nhầm; hóa đơn đó gắn lại được cho chứng từ khác. */
    @PostMapping("/{id}/invoices/{linkId}/remove")
    public ResponseEntity<AssetDisposalView> removeInvoice(
            @PathVariable UUID id,
            @PathVariable UUID linkId,
            @Valid @RequestBody AssetDisposalInvoiceRemoveRequest request) {
        return withETag(service.removeInvoice(id, linkId, request.reason().strip()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ResponseEntity<AssetDisposalView> created(AssetDisposalDetail detail) {
        return ResponseEntity.created(
                        URI.create(BASE_PATH + "/" + detail.disposal().requireId()))
                .eTag(ETags.of(detail.disposal()))
                .body(view(detail));
    }

    private static ResponseEntity<AssetDisposalView> withETag(AssetDisposalDetail detail) {
        return ResponseEntity.ok().eTag(ETags.of(detail.disposal())).body(view(detail));
    }

    private static AssetDisposalSummaryView summary(AssetDisposal disposal) {
        return new AssetDisposalSummaryView(
                disposal.requireId(),
                disposal.getDocNo(),
                disposal.getDocDate(),
                disposal.getOrgUnitId(),
                disposal.getStatus(),
                disposal.getKind(),
                disposal.getReason(),
                disposal.getMinutesNo(),
                disposal.getTotalInitial(),
                disposal.getTotalWrittenOff(),
                disposal.getReversalOfId(),
                disposal.getReversedById(),
                Objects.requireNonNull(disposal.getVersion(), "version"));
    }

    private static AssetDisposalView view(AssetDisposalDetail detail) {
        AssetDisposal disposal = detail.disposal();
        return new AssetDisposalView(
                disposal.requireId(),
                disposal.getDocNo(),
                disposal.getDocDate(),
                disposal.getOrgUnitId(),
                disposal.getStatus(),
                disposal.getKind(),
                disposal.getReason(),
                disposal.getMinutesNo(),
                disposal.getMinutesDate(),
                disposal.getTotalInitial(),
                disposal.getTotalDepreciation(),
                disposal.getTotalWrittenOff(),
                disposal.getReversalOfId(),
                disposal.getReversedById(),
                disposal.sortedLines().stream()
                        .map(line -> new AssetDisposalLineView(
                                line.getLineNo(),
                                line.getFixedAssetId(),
                                line.getDeferredExpenseId(),
                                line.getInitialAmount(),
                                line.getAccumulatedBefore(),
                                line.getDepreciationAmount(),
                                line.getWrittenOffAmount(),
                                line.getWriteOffAccount(),
                                line.getOrgUnitId()))
                        .toList(),
                detail.invoices().stream()
                        .map(invoice -> new AssetDisposalInvoiceView(
                                invoice.linkId(),
                                invoice.docType(),
                                invoice.docId(),
                                invoice.docNo(),
                                invoice.amount(),
                                invoice.reversed(),
                                invoice.currentDocId()))
                        .toList(),
                disposal.getReversalOfId() != null
                        ? null
                        : new AssetDisposalResultView(
                                detail.income(), disposal.getTotalWrittenOff(), detail.cost(), detail.profit()),
                Objects.requireNonNull(disposal.getVersion(), "version"));
    }

    /** Thân lập và sửa chứng từ; số tiền do hệ thống tính. */
    public record AssetDisposalRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull AssetDisposalKind kind,
            @NotBlank @Size(min = 10, max = 500) String reason,
            @NotBlank @Size(max = 50) String minutesNo,
            @NotNull LocalDate minutesDate,
            @NotEmpty @Size(max = 200) List<@Valid @NotNull AssetDisposalCardRequest> lines) {

        AssetDisposal.Header header() {
            return new AssetDisposal.Header(orgUnitId, docDate, kind, reason.strip(), minutesNo.strip(), minutesDate);
        }

        List<DisposalCards.Selection> selections() {
            return lines.stream().map(AssetDisposalCardRequest::toSelection).toList();
        }
    }

    /**
     * Một thẻ: tài sản cố định hoặc chi phí chờ phân bổ. {@code writeOffAccount} trống thì tài sản vào 811, thẻ 242 vào tài khoản chi phí của
     * thẻ.
     */
    public record AssetDisposalCardRequest(
            @Nullable UUID fixedAssetId,
            @Nullable UUID deferredExpenseId,
            @Nullable @Size(max = 20) String writeOffAccount) {

        DisposalCards.Selection toSelection() {
            String account = writeOffAccount;
            return new DisposalCards.Selection(
                    fixedAssetId, deferredExpenseId, account == null || account.isBlank() ? null : account.strip());
        }
    }

    public record AssetDisposalCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record AssetDisposalApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày (trống là hôm nay) và lý do đảo, 10–500 ký tự. */
    public record AssetDisposalReverseRequest(
            @Nullable LocalDate docDate, @Nullable String reason) {}

    public record AssetDisposalSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            AssetDisposalKind kind,
            String reason,
            String minutesNo,
            BigDecimal totalInitial,
            BigDecimal totalWrittenOff,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}

    /**
     * {@code accumulatedBefore} là hao mòn hoặc số đã phân bổ của thẻ lúc tính, {@code depreciationAmount} là khấu hao còn thiếu tới hết tháng
     * ghi giảm, {@code writtenOffAmount} là phần còn lại ghi vào {@code writeOffAccount}.
     */
    public record AssetDisposalLineView(
            int lineNo,
            @Nullable UUID fixedAssetId,
            @Nullable UUID deferredExpenseId,
            BigDecimal initialAmount,
            BigDecimal accumulatedBefore,
            BigDecimal depreciationAmount,
            BigDecimal writtenOffAmount,
            String writeOffAccount,
            UUID orgUnitId) {}

    /**
     * Hóa đơn đang gắn: {@code amount} là số trước thuế trên sổ cái, theo cả hóa đơn thay thế; {@code reversed} là hóa đơn mua đã bị đảo, lần gắn
     * hết tác dụng; {@code currentDocId} là hóa đơn mới nhất của chuỗi thay thế.
     */
    public record AssetDisposalInvoiceView(
            UUID linkId,
            DisposalInvoiceType docType,
            UUID docId,
            String docNo,
            BigDecimal amount,
            boolean reversed,
            UUID currentDocId) {}

    /** Kết quả của lần ghi giảm, trước thuế: {@code profit} = tiền bán − giá trị còn lại − chi phí thanh lý; âm là lỗ. */
    public record AssetDisposalResultView(
            BigDecimal income, BigDecimal writtenOff, BigDecimal cost, BigDecimal profit) {}

    /** Số chứng từ nội bộ của hóa đơn: {@code HDB-…} hoặc {@code HDMV-…}. */
    public record AssetDisposalInvoiceRequest(
            @NotNull DisposalInvoiceType docType,
            @NotBlank @Size(max = 30) String docNo) {}

    /** Lý do gỡ, 10–500 ký tự. */
    public record AssetDisposalInvoiceRemoveRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    public record AssetDisposalView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            AssetDisposalKind kind,
            String reason,
            String minutesNo,
            LocalDate minutesDate,
            BigDecimal totalInitial,
            BigDecimal totalDepreciation,
            BigDecimal totalWrittenOff,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            List<AssetDisposalLineView> lines,
            List<AssetDisposalInvoiceView> invoices,
            @Nullable AssetDisposalResultView result,
            long version) {}
}
