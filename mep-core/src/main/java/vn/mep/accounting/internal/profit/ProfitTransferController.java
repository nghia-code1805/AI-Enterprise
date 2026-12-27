package vn.mep.accounting.internal.profit;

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

/** Chứng từ chuyển lợi nhuận đầu năm ({@code /api/profit-transfers}, ADR 0071). Tính lại, xóa, duyệt và trả về cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping(ProfitTransferController.BASE_PATH)
public class ProfitTransferController {

    static final String BASE_PATH = "/api/profit-transfers";

    private final ProfitTransferService service;

    ProfitTransferController(ProfitTransferService service) {
        this.service = service;
    }

    /** Chứng từ của năm {@code year}, không kèm dòng. */
    @GetMapping
    public PageResult<ProfitTransferSummaryView> list(
            @RequestParam int year,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docNo", "createdAt"},
                            defaultSort = "createdAt,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(year, status, pageQuery.toPageable())).map(ProfitTransferController::summary);
    }

    /** Lập chứng từ nháp ngày 01/01, hệ thống tính dòng. */
    @PostMapping
    public ResponseEntity<ProfitTransferView> create(@Valid @RequestBody ProfitTransferCreateRequest request) {
        return created(service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.targetAccount(),
                request.description()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProfitTransferView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping("/{id}/recalculate")
    public ResponseEntity<ProfitTransferView> recalculate(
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
    public ResponseEntity<ProfitTransferView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable ProfitTransferCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<ProfitTransferView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ProfitTransferApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<ProfitTransferView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ProfitTransferCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ, cùng ngày 01/01. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<ProfitTransferView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable ProfitTransferReverseRequest request) {
        return created(service.reverse(id, request == null ? null : request.description()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ResponseEntity<ProfitTransferView> created(ProfitTransfer transfer) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + transfer.requireId()))
                .eTag(ETags.of(transfer))
                .body(view(transfer));
    }

    private static ResponseEntity<ProfitTransferView> withETag(ProfitTransfer transfer) {
        return ResponseEntity.ok().eTag(ETags.of(transfer)).body(view(transfer));
    }

    private static ProfitTransferSummaryView summary(ProfitTransfer transfer) {
        return new ProfitTransferSummaryView(
                transfer.requireId(),
                transfer.getDocNo(),
                transfer.getDocDate(),
                transfer.getOrgUnitId(),
                transfer.getStatus(),
                transfer.getFiscalYear(),
                transfer.getTotalAmount(),
                transfer.getDescription(),
                transfer.getReversalOfId(),
                Objects.requireNonNull(transfer.getVersion(), "version"));
    }

    private static ProfitTransferView view(ProfitTransfer transfer) {
        return new ProfitTransferView(
                transfer.requireId(),
                transfer.getDocNo(),
                transfer.getDocDate(),
                transfer.getOrgUnitId(),
                transfer.getStatus(),
                transfer.getFiscalYear(),
                transfer.getTargetAccount(),
                transfer.getTotalAmount(),
                transfer.getDescription(),
                transfer.getReversalOfId(),
                transfer.sortedLines().stream()
                        .map(line -> new ProfitTransferLineView(
                                line.getLineNo(),
                                line.getAccountCode(),
                                line.getBalance().negate(),
                                line.getTransferred(),
                                line.getAmount().negate()))
                        .toList(),
                Objects.requireNonNull(transfer.getVersion(), "version"));
    }

    /** {@code year} là năm nhận: chuyển lợi nhuận tới hết năm trước đó. {@code targetAccount} trống là 4211. */
    public record ProfitTransferCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2001) @Max(2999) int year,
            @Nullable @Size(max = 20) String targetAccount,
            @Nullable @Size(max = 1000) String description) {}

    public record ProfitTransferCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record ProfitTransferApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record ProfitTransferReverseRequest(
            @Nullable @Size(max = 1000) String description) {}

    public record ProfitTransferSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int fiscalYear,
            BigDecimal totalAmount,
            String description,
            @Nullable UUID reversalOfId,
            long version) {}

    /**
     * Một tài khoản 4212: {@code profit} là lợi nhuận tới hết năm trước, {@code transferred} là số đã chuyển trong năm, {@code amount} là số chứng từ này
     * chuyển. Lãi là số dương, lỗ là số âm.
     */
    public record ProfitTransferLineView(
            int lineNo, String accountCode, BigDecimal profit, BigDecimal transferred, BigDecimal amount) {}

    public record ProfitTransferView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int fiscalYear,
            String targetAccount,
            BigDecimal totalAmount,
            String description,
            @Nullable UUID reversalOfId,
            List<ProfitTransferLineView> lines,
            long version) {}
}
