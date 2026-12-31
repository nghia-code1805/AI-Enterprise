package vn.mep.accounting.internal.asset;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

/**
 * Chứng từ ghi tăng TSCĐ FA-ACQ ({@code /api/asset-acquisitions}, ADR 0038). Quyền kiểm ở {@link AssetAcquisitionService}; sửa,
 * xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(AssetAcquisitionController.BASE_PATH)
public class AssetAcquisitionController {

    static final String BASE_PATH = "/api/asset-acquisitions";

    private final AssetAcquisitionService service;

    AssetAcquisitionController(AssetAcquisitionService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, {@code q} tìm trong số chứng từ, số hóa đơn, mã thẻ, tên và diễn giải. */
    @GetMapping
    public PageResult<AssetAcquisitionView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID supplierId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new AssetAcquisitionService.Filter(q, status, orgUnitId, supplierId),
                        pageQuery.toPageable()))
                .map(AssetAcquisitionController::view);
    }

    /** Lập chứng từ nháp: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<AssetAcquisitionView> create(@Valid @RequestBody AssetAcquisitionWriteRequest request) {
        AssetAcquisition acquisition = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + acquisition.requireId()))
                .eTag(ETags.of(acquisition))
                .body(view(acquisition));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AssetAcquisitionView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<AssetAcquisitionView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody AssetAcquisitionWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<AssetAcquisitionView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable AssetAcquisitionCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, tạo thẻ TSCĐ, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<AssetAcquisitionView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable AssetAcquisitionApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<AssetAcquisitionView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable AssetAcquisitionCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<AssetAcquisitionView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable AssetAcquisitionReverseRequest request) {
        AssetAcquisition reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.reason());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static AssetAcquisition.Content content(AssetAcquisitionWriteRequest request) {
        String vatAccount =
                request.vatAccount() == null ? null : request.vatAccount().strip();
        String invoiceNo = request.invoiceNo() == null || request.invoiceNo().isBlank()
                ? null
                : request.invoiceNo().strip();
        return new AssetAcquisition.Content(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.supplierId(), "supplierId"),
                invoiceNo,
                request.invoiceDate(),
                request.assetCode().strip(),
                request.assetName().strip(),
                Objects.requireNonNull(request.assetOrgUnitId(), "assetOrgUnitId"),
                request.assetAccount().strip(),
                request.accumulatedAccount().strip(),
                request.expenseAccount().strip(),
                vatAccount == null || vatAccount.isEmpty() ? null : vatAccount,
                Objects.requireNonNull(request.cost(), "cost"),
                request.vatAmount() == null ? BigDecimal.ZERO : request.vatAmount(),
                request.usefulLifeMonths(),
                Objects.requireNonNull(request.inServiceDate(), "inServiceDate"),
                request.description().strip());
    }

    private static ResponseEntity<AssetAcquisitionView> withETag(AssetAcquisition acquisition) {
        return ResponseEntity.ok().eTag(ETags.of(acquisition)).body(view(acquisition));
    }

    private static AssetAcquisitionView view(AssetAcquisition a) {
        return new AssetAcquisitionView(
                a.requireId(),
                a.getDocNo(),
                a.getDocDate(),
                a.getOrgUnitId(),
                a.getStatus(),
                a.getSupplierId(),
                a.getInvoiceNo(),
                a.getInvoiceDate(),
                a.getAssetCode(),
                a.getAssetName(),
                a.getAssetOrgUnitId(),
                a.getAssetAccount(),
                a.getAccumulatedAccount(),
                a.getExpenseAccount(),
                a.getVatAccount(),
                a.getCost(),
                a.getVatAmount(),
                a.getUsefulLifeMonths(),
                a.getInServiceDate(),
                a.getDescription(),
                a.getReversalOfId(),
                a.getReversedById(),
                Objects.requireNonNull(a.getVersion(), "version"));
    }

    /** Thân của lập và sửa chứng từ nháp. */
    public record AssetAcquisitionWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID supplierId,
            @Nullable @Size(max = 50) String invoiceNo,
            @Nullable LocalDate invoiceDate,
            @NotBlank @Size(max = 30) String assetCode,
            @NotBlank @Size(max = 200) String assetName,
            @NotNull UUID assetOrgUnitId,
            @NotBlank @Size(max = 20) String assetAccount,
            @NotBlank @Size(max = 20) String accumulatedAccount,
            @NotBlank @Size(max = 20) String expenseAccount,
            @Nullable @Size(max = 20) String vatAccount,
            @NotNull BigDecimal cost,
            @Nullable BigDecimal vatAmount,
            @Min(1) @Max(1200) int usefulLifeMonths,
            @NotNull LocalDate inServiceDate,
            @NotBlank @Size(max = 1000) String description) {}

    public record AssetAcquisitionCommentRequest(@Nullable String comment) {}

    /** Ngày (trống là hôm nay) và lý do đảo, 10–500 ký tự. */
    public record AssetAcquisitionReverseRequest(
            @Nullable LocalDate docDate, @Nullable String reason) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record AssetAcquisitionApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record AssetAcquisitionView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID supplierId,
            @Nullable String invoiceNo,
            @Nullable LocalDate invoiceDate,
            String assetCode,
            String assetName,
            UUID assetOrgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            @Nullable String vatAccount,
            BigDecimal cost,
            BigDecimal vatAmount,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            String description,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}
}
