package vn.mep.accounting.internal.opening;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
import org.springframework.web.bind.annotation.RestController;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Chứng từ số dư đầu kỳ ({@code /api/opening-balances}, ADR 0045). Dòng nạp bằng khung nhập ({@code POST /api/import-batches} với
 * loại {@code OPENING_ACCOUNT}, {@code OPENING_OPEN_ITEM}, {@code OPENING_FIXED_ASSET}, {@code OPENING_DEFERRED_EXPENSE}, {@code OPENING_WIP}), không có
 * API sửa dòng. Quyền kiểm ở {@link OpeningBalanceService}; xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(OpeningBalanceController.BASE_PATH)
public class OpeningBalanceController {

    static final String BASE_PATH = "/api/opening-balances";

    private final OpeningBalanceService service;

    OpeningBalanceController(OpeningBalanceService service) {
        this.service = service;
    }

    /** Chứng từ số dư đầu kỳ của doanh nghiệp (mỗi doanh nghiệp tối đa một); chưa lập thì 404. */
    @GetMapping("/current")
    public ResponseEntity<OpeningBalanceView> current() {
        OpeningBalance document = service.current()
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Chưa lập chứng từ số dư đầu kỳ."));
        return withETag(document);
    }

    /** Lập chứng từ nháp chưa có dòng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<OpeningBalanceView> create(@Valid @RequestBody OpeningBalanceCreateRequest request) {
        OpeningBalance document = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + document.requireId()))
                .eTag(ETags.of(document))
                .body(view(document, service.summary(document.requireId())));
    }

    /** Phần đầu, số dòng từng phần và kết quả đối chiếu. */
    @GetMapping("/{id}")
    public ResponseEntity<OpeningBalanceView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @GetMapping("/{id}/account-lines")
    public PageResult<OpeningAccountLineView> accountLines(
            @PathVariable UUID id,
            @SortableBy(
                            value = {"lineNo"},
                            defaultSort = "lineNo,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.accountLines(id, pageQuery.toPageable())).map(line -> {
            OpeningBalance.AccountBalance c = line.content();
            return new OpeningAccountLineView(
                    line.getLineNo(), c.accountCode(), c.debit(), c.credit(), c.description());
        });
    }

    @GetMapping("/{id}/open-item-lines")
    public PageResult<OpeningOpenItemLineView> openItemLines(
            @PathVariable UUID id,
            @SortableBy(
                            value = {"lineNo"},
                            defaultSort = "lineNo,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.openItemLines(id, pageQuery.toPageable())).map(line -> {
            OpeningBalance.OpenItem c = line.content();
            return new OpeningOpenItemLineView(
                    line.getLineNo(),
                    c.accountCode(),
                    c.partnerType(),
                    c.partnerId(),
                    c.invoiceNo(),
                    c.invoiceDate(),
                    c.dueDate(),
                    c.debit(),
                    c.credit(),
                    c.description());
        });
    }

    @GetMapping("/{id}/asset-lines")
    public PageResult<OpeningAssetLineView> assetLines(
            @PathVariable UUID id,
            @SortableBy(
                            value = {"lineNo"},
                            defaultSort = "lineNo,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.assetLines(id, pageQuery.toPageable())).map(line -> {
            OpeningBalance.Asset c = line.content();
            return new OpeningAssetLineView(
                    line.getLineNo(),
                    c.code(),
                    c.name(),
                    c.orgUnitId(),
                    c.assetAccount(),
                    c.accumulatedAccount(),
                    c.expenseAccount(),
                    c.originalCost(),
                    c.accumulatedDepreciation(),
                    c.remainingMonths(),
                    c.inServiceDate());
        });
    }

    @GetMapping("/{id}/deferred-lines")
    public PageResult<OpeningDeferredLineView> deferredLines(
            @PathVariable UUID id,
            @SortableBy(
                            value = {"lineNo"},
                            defaultSort = "lineNo,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.deferredLines(id, pageQuery.toPageable())).map(line -> {
            OpeningBalance.DeferredItem c = line.content();
            return new OpeningDeferredLineView(
                    line.getLineNo(),
                    c.code(),
                    c.name(),
                    c.orgUnitId(),
                    c.deferredAccount(),
                    c.expenseAccount(),
                    c.remainingAmount(),
                    c.remainingPeriods());
        });
    }

    @GetMapping("/{id}/wip-lines")
    public PageResult<OpeningWipLineView> wipLines(
            @PathVariable UUID id,
            @SortableBy(
                            value = {"lineNo"},
                            defaultSort = "lineNo,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.wipLines(id, pageQuery.toPageable())).map(line -> {
            OpeningBalance.WipItem c = line.content();
            return new OpeningWipLineView(
                    line.getLineNo(),
                    c.productionOrderId(),
                    c.accountCode(),
                    c.materialAmount(),
                    c.laborAmount(),
                    c.overheadAmount());
        });
    }

    /** Xóa bản nháp cùng mọi dòng, để làm lại. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    /** Trình duyệt: đối chiếu phải khớp và bút toán phải ghi được. */
    @PostMapping("/{id}/submit")
    public ResponseEntity<OpeningBalanceView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable OpeningBalanceCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, ghi sổ, sinh công nợ và thẻ, rồi chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<OpeningBalanceView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable OpeningBalanceApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<OpeningBalanceView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable OpeningBalanceCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private ResponseEntity<OpeningBalanceView> withETag(OpeningBalance document) {
        return ResponseEntity.ok().eTag(ETags.of(document)).body(view(document, service.summary(document.requireId())));
    }

    private static OpeningBalanceView view(OpeningBalance document, OpeningBalanceService.Summary summary) {
        return new OpeningBalanceView(
                document.requireId(),
                document.getDocNo(),
                document.getDocDate(),
                document.getOrgUnitId(),
                document.getDescription(),
                document.getStatus(),
                summary.lineCounts(),
                summary.reconciliation().ok(),
                summary.reconciliation().checks().stream()
                        .map(c -> new OpeningBalanceCheckView(
                                c.area().name(), c.accountCode(), c.ledger(), c.detail(), c.matches()))
                        .toList(),
                Objects.requireNonNull(document.getVersion(), "version"));
    }

    public record OpeningBalanceCreateRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotBlank @Size(max = 1000) String description) {}

    public record OpeningBalanceCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record OpeningBalanceApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /**
     * Một phép đối chiếu: {@code area} là {@code BALANCE} (tổng Nợ với tổng Có), {@code OPEN_ITEM}, {@code ASSET_COST},
     * {@code ASSET_ACCUMULATED}, {@code DEFERRED_EXPENSE} hoặc {@code WORK_IN_PROGRESS}; {@code ledger} theo số dư tài khoản, {@code detail} cộng từ chi tiết.
     */
    public record OpeningBalanceCheckView(
            String area, @Nullable String accountCode, BigDecimal ledger, BigDecimal detail, boolean matches) {}

    public record OpeningBalanceView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            String description,
            DocumentStatus status,
            Map<OpeningSection, Integer> lineCounts,
            boolean reconciled,
            List<OpeningBalanceCheckView> checks,
            long version) {}

    public record OpeningAccountLineView(
            int lineNo,
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description) {}

    public record OpeningOpenItemLineView(
            int lineNo,
            String accountCode,
            PartnerType partnerType,
            UUID partnerId,
            String invoiceNo,
            LocalDate invoiceDate,
            @Nullable LocalDate dueDate,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description) {}

    public record OpeningAssetLineView(
            int lineNo,
            String code,
            String name,
            UUID orgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            BigDecimal originalCost,
            BigDecimal accumulatedDepreciation,
            int remainingMonths,
            LocalDate inServiceDate) {}

    public record OpeningDeferredLineView(
            int lineNo,
            String code,
            String name,
            UUID orgUnitId,
            String deferredAccount,
            String expenseAccount,
            BigDecimal remainingAmount,
            int remainingPeriods) {}

    public record OpeningWipLineView(
            int lineNo,
            UUID productionOrderId,
            String accountCode,
            BigDecimal materialAmount,
            BigDecimal laborAmount,
            BigDecimal overheadAmount) {}
}
