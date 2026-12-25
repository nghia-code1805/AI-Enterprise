package vn.mep.accounting.internal.costing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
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
 * Chứng từ giá thành ({@code /api/costing-runs}, ADR 0052). Quyền kiểm ở {@link CostingRunService}; sửa, tính lại, xóa và trả về cần
 * {@code If-Match}. Các thao tác ghi trả bản tóm tắt; bảng giá thành đọc ở {@code GET /{id}}.
 */
@RestController
@Profile("api")
@RequestMapping(CostingRunController.BASE_PATH)
public class CostingRunController {

    static final String BASE_PATH = "/api/costing-runs";

    private final CostingRunService service;

    CostingRunController(CostingRunService service) {
        this.service = service;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, lọc theo trạng thái nếu có. */
    @GetMapping
    public PageResult<CostingRunSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, pageQuery.toPageable()))
                .map(CostingRunController::summary);
    }

    /** Lập chứng từ nháp cho một tháng và tính giá thành: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<CostingRunSummaryView> create(@Valid @RequestBody CostingRunCreateRequest request) {
        CostingRun run = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.year(),
                request.month(),
                draft(request.wipMethod(), request.description(), request.exclusions(), request.wipOverrides()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + run.requireId()))
                .eTag(ETags.of(run))
                .body(summary(run));
    }

    /** Chứng từ kèm bảng giá thành từng lệnh, phần vượt mức và dở dang nhập tay. */
    @GetMapping("/{id}")
    public ResponseEntity<CostingRunView> get(@PathVariable UUID id) {
        CostingRunService.Detail detail = service.get(id);
        CostingRun run = detail.run();
        return ResponseEntity.ok()
                .eTag(ETags.of(run))
                .body(new CostingRunView(
                        summary(run),
                        detail.sheets().stream().map(CostSheetView::of).toList(),
                        detail.exclusions().stream()
                                .map(entry -> new CostingExclusionBody(
                                        entry.orderId(),
                                        entry.orgUnitId(),
                                        entry.accountCode(),
                                        entry.amount(),
                                        entry.reason()))
                                .toList(),
                        detail.wipOverrides().stream()
                                .map(entry -> new CostingWipOverrideBody(
                                        entry.orderId(), entry.wipQuantity(), entry.materialAmount(), entry.reason()))
                                .toList(),
                        detail.unitsWithoutPayroll()));
    }

    /** Chi phí nhân công, chi phí chung của từng đơn vị chia cho từng lệnh. */
    @GetMapping("/{id}/allocations")
    public List<CostingAllocationView> allocations(@PathVariable UUID id) {
        return service.allocations(id).stream()
                .map(part -> new CostingAllocationView(
                        part.accountCode(),
                        part.orgUnitId(),
                        part.orderId(),
                        part.basis(),
                        part.weight(),
                        part.amount()))
                .toList();
    }

    /** Chênh lệch giá thực tế so với giá tạm của từng mặt hàng, chia theo nơi hàng đang ở hoặc đã đi. */
    @GetMapping("/{id}/variances")
    public List<CostingVarianceView> variances(@PathVariable UUID id) {
        return service.variances(id).stream()
                .map(part -> new CostingVarianceView(
                        part.itemId(),
                        part.target().name(),
                        part.warehouseId(),
                        part.consignment(),
                        part.orderId(),
                        part.quantity(),
                        part.amount()))
                .toList();
    }

    /** Thay phần nhập tay của chứng từ nháp rồi tính lại. */
    @PutMapping("/{id}")
    public ResponseEntity<CostingRunSummaryView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CostingRunUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                draft(request.wipMethod(), request.description(), request.exclusions(), request.wipOverrides())));
    }

    /** Tính lại chứng từ nháp theo số liệu hiện tại, giữ phần nhập tay. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<CostingRunSummaryView> recalculate(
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
    public ResponseEntity<CostingRunSummaryView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable CostingRunCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<CostingRunSummaryView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable CostingRunCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; đủ cấp thì ghi sổ giá thành ngay. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<CostingRunSummaryView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable CostingRunApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Lập phiếu đảo nháp, cùng ngày cuối tháng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<CostingRunSummaryView> reverse(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable CostingRunReverseRequest request) {
        CostingRun reversal = service.reverse(id, request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(summary(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static CostingRunService.Draft draft(
            @Nullable WipMethod method,
            @Nullable String description,
            @Nullable List<CostingExclusionBody> exclusions,
            @Nullable List<CostingWipOverrideBody> overrides) {
        return new CostingRunService.Draft(
                method == null ? WipMethod.MATERIAL : method,
                description,
                exclusions == null
                        ? List.of()
                        : exclusions.stream()
                                .map(body -> new CostingExclusion.Entry(
                                        body.productionOrderId(),
                                        body.orgUnitId(),
                                        body.accountCode().strip().toUpperCase(Locale.ROOT),
                                        body.amount(),
                                        body.reason().strip()))
                                .toList(),
                overrides == null
                        ? List.of()
                        : overrides.stream()
                                .map(body -> new CostingWipOverride.Entry(
                                        body.productionOrderId(),
                                        body.wipQuantity(),
                                        body.materialAmount(),
                                        body.reason().strip()))
                                .toList());
    }

    private static ResponseEntity<CostingRunSummaryView> withETag(CostingRun run) {
        return ResponseEntity.ok().eTag(ETags.of(run)).body(summary(run));
    }

    private static CostingRunSummaryView summary(CostingRun run) {
        return new CostingRunSummaryView(
                run.requireId(),
                run.getDocNo(),
                run.getDocDate(),
                run.getOrgUnitId(),
                run.getStatus(),
                run.getPeriodYear(),
                run.getPeriodMonth(),
                run.getWipMethod(),
                run.getTotalCost(),
                run.getTotalExcluded(),
                run.getTotalVariance(),
                run.getDescription(),
                run.getReversalOfId(),
                Objects.requireNonNull(run.getVersion(), "version"));
    }

    /**
     * Thân lập chứng từ: pháp nhân lập, tháng, cách tính dở dang (bỏ trống là {@code MATERIAL}), phần vượt mức và dở dang theo kiểm kê
     * nếu có.
     */
    public record CostingRunCreateRequest(
            @NotNull UUID orgUnitId,
            @Min(2000) @Max(2999) int year,
            @Min(1) @Max(12) int month,
            @Nullable WipMethod wipMethod,
            @Nullable @Size(max = 1000) String description,
            @Nullable @Size(max = 500) List<@Valid @NotNull CostingExclusionBody> exclusions,
            @Nullable @Size(max = 500) List<@Valid @NotNull CostingWipOverrideBody> wipOverrides) {}

    /** Thân sửa chứng từ nháp: thay cả phần nhập tay. */
    public record CostingRunUpdateRequest(
            @Nullable WipMethod wipMethod,
            @Nullable @Size(max = 1000) String description,
            @Nullable @Size(max = 500) List<@Valid @NotNull CostingExclusionBody> exclusions,
            @Nullable @Size(max = 500) List<@Valid @NotNull CostingWipOverrideBody> wipOverrides) {}

    /** Chi phí vượt mức bình thường, vào 632 thay vì giá thành: của một lệnh hoặc của chi phí chung một đơn vị. */
    public record CostingExclusionBody(
            @Nullable UUID productionOrderId,
            @Nullable UUID orgUnitId,
            @NotBlank @Size(max = 20) String accountCode,
            @NotNull @Digits(integer = 19, fraction = 0) BigDecimal amount,
            @NotBlank @Size(max = 500) String reason) {}

    /** Dở dang cuối tháng theo kiểm kê của một lệnh: số sản phẩm hoặc tiền nguyên vật liệu. */
    public record CostingWipOverrideBody(
            @NotNull UUID productionOrderId,
            @Nullable @Digits(integer = 15, fraction = 4) BigDecimal wipQuantity,
            @Nullable @Digits(integer = 19, fraction = 0) BigDecimal materialAmount,
            @NotBlank @Size(max = 500) String reason) {}

    public record CostingRunCommentRequest(@Nullable String comment) {}

    /** Ý kiến và lý do ngoại lệ tách nhiệm (nếu có) của lần duyệt. */
    public record CostingRunApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record CostingRunReverseRequest(
            @Nullable @Size(max = 1000) String description) {}

    public record CostingRunSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            int periodYear,
            int periodMonth,
            WipMethod wipMethod,
            BigDecimal totalCost,
            BigDecimal totalExcluded,
            BigDecimal totalVariance,
            String description,
            @Nullable UUID reversalOfId,
            long version) {}

    /** {@code unitsWithoutPayroll}: cảnh báo pháp nhân có người có hợp đồng mà chưa lập bảng lương của tháng; không chặn chứng từ. */
    public record CostingRunView(
            CostingRunSummaryView run,
            List<CostSheetView> sheets,
            List<CostingExclusionBody> exclusions,
            List<CostingWipOverrideBody> wipOverrides,
            List<UUID> unitsWithoutPayroll) {}

    /**
     * Bảng giá thành của một lệnh: dở dang đầu, chi phí ba khoản mục (621 kèm chênh lệch bán thành phẩm đã dùng), phần vượt mức và phế
     * liệu, dở dang cuối, tổng và đơn giá thực tế, giá tạm và chênh lệch.
     */
    public record CostSheetView(
            UUID productionOrderId,
            UUID workshopId,
            UUID itemId,
            int level,
            boolean closed,
            BigDecimal openingMaterial,
            BigDecimal openingLabor,
            BigDecimal openingOverhead,
            BigDecimal materialCost,
            BigDecimal varianceIn,
            BigDecimal laborCost,
            BigDecimal overheadCost,
            BigDecimal excludedAmount,
            BigDecimal scrapAmount,
            BigDecimal closingMaterial,
            BigDecimal closingLabor,
            BigDecimal closingOverhead,
            BigDecimal receivedQuantity,
            BigDecimal wipQuantity,
            BigDecimal equivalentQuantity,
            BigDecimal totalCost,
            @Nullable BigDecimal unitCost,
            BigDecimal provisionalAmount,
            BigDecimal varianceAmount) {

        static CostSheetView of(Costing.Sheet sheet) {
            return new CostSheetView(
                    sheet.orderId(),
                    sheet.workshopId(),
                    sheet.itemId(),
                    sheet.level(),
                    sheet.closed(),
                    sheet.openingMaterial(),
                    sheet.openingLabor(),
                    sheet.openingOverhead(),
                    sheet.materialCost(),
                    sheet.varianceIn(),
                    sheet.laborCost(),
                    sheet.overheadCost(),
                    sheet.excluded(),
                    sheet.scrap(),
                    sheet.closingMaterial(),
                    sheet.closingLabor(),
                    sheet.closingOverhead(),
                    sheet.received(),
                    sheet.wipQuantity(),
                    sheet.equivalentQuantity(),
                    sheet.totalCost(),
                    sheet.unitCost(),
                    sheet.provisional(),
                    sheet.variance());
        }
    }

    public record CostingAllocationView(
            String accountCode,
            UUID orgUnitId,
            UUID productionOrderId,
            AllocationBasis basis,
            BigDecimal weight,
            BigDecimal amount) {}

    /** Nơi nhận: {@code STOCK} tồn cuối tháng ở một kho, {@code ORDER} lệnh đã dùng, {@code COGS} giá vốn. */
    public record CostingVarianceView(
            UUID itemId,
            String target,
            @Nullable UUID warehouseId,
            boolean consignment,
            @Nullable UUID productionOrderId,
            BigDecimal quantity,
            BigDecimal amount) {}
}
