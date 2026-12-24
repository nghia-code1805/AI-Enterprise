package vn.mep.quality.internal.inspection;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** API phiếu kiểm tra ({@code /api/inspections}). */
@RestController
@Profile("api")
@RequestMapping(InspectionController.BASE_PATH)
public class InspectionController {

    static final String BASE_PATH = "/api/inspections";

    private final InspectionService service;

    InspectionController(InspectionService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<InspectionSummaryView> list(
            @RequestParam(required = false) @Nullable InspectionStage stage,
            @RequestParam(required = false) @Nullable InspectionStatus status,
            @RequestParam(required = false) @Nullable UUID stockMoveId,
            @RequestParam(required = false) @Nullable UUID productionOrderId,
            @SortableBy(
                            value = {"inspectedOn", "createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(stage, status, stockMoveId, productionOrderId, pageQuery.toPageable()))
                .map(InspectionController::summary);
    }

    @GetMapping("/{id}")
    public ResponseEntity<InspectionView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Lập phiếu cho dòng phiếu nhập mua (IQC) hoặc nhập sản phẩm (FQC); khâu suy từ loại phiếu nhập. */
    @PostMapping("/from-receipt-line")
    public ResponseEntity<InspectionView> createForReceipt(
            @Valid @RequestBody InspectionFromReceiptLineRequest request) {
        return created(service.createForReceipt(request.stockMoveLineId(), request.inspectedOn()));
    }

    /** Lập phiếu kiểm tra trong quá trình (IPQC) cho một công đoạn của lệnh đang mở. */
    @PostMapping("/from-operation")
    public ResponseEntity<InspectionView> createForOperation(
            @Valid @RequestBody InspectionFromOperationRequest request) {
        return created(service.createForOperation(request.operationId(), request.inspectedOn()));
    }

    /** Ghi số và kết quả; thân là toàn bộ nội dung, chỉ tiêu không gửi là chưa kiểm. */
    @PutMapping("/{id}")
    public ResponseEntity<InspectionView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody InspectionUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                new InspectionService.Content(
                        request.inspectedOn(),
                        request.sampledQuantity(),
                        request.acceptedQuantity(),
                        request.rejectedQuantity(),
                        blankToNull(request.note()),
                        request.results().stream()
                                .map(line -> new InspectionService.ResultInput(
                                        line.lineNo(), line.measuredValue(), line.passed(), blankToNull(line.note())))
                                .toList())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/conclude")
    public ResponseEntity<InspectionView> conclude(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.conclude(id, ETags.parseIfMatch(ifMatch)));
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseEntity<InspectionView> created(Inspection inspection) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + inspection.requireId()))
                .eTag(ETags.of(inspection))
                .body(view(inspection));
    }

    private static ResponseEntity<InspectionView> withETag(Inspection inspection) {
        return ResponseEntity.ok().eTag(ETags.of(inspection)).body(view(inspection));
    }

    private static InspectionSummaryView summary(Inspection inspection) {
        return new InspectionSummaryView(
                inspection.requireId(),
                inspection.getStage(),
                inspection.getItemId(),
                inspection.getStockMoveId(),
                inspection.getStockMoveLineId(),
                inspection.getProductionOrderId(),
                inspection.getInspectedOn(),
                inspection.getAcceptedQuantity(),
                inspection.getRejectedQuantity(),
                inspection.getStatus(),
                Objects.requireNonNull(inspection.getVersion(), "version"));
    }

    private static InspectionView view(Inspection inspection) {
        return new InspectionView(
                inspection.requireId(),
                inspection.getStage(),
                inspection.getInspectionPlanId(),
                inspection.getItemId(),
                inspection.getUomId(),
                inspection.getStockMoveId(),
                inspection.getStockMoveLineId(),
                inspection.getProductionOrderId(),
                inspection.getOperationId(),
                inspection.getInspectedOn(),
                inspection.getSampleSize(),
                inspection.getSampledQuantity(),
                inspection.getAcceptedQuantity(),
                inspection.getRejectedQuantity(),
                inspection.getNote(),
                inspection.getStatus(),
                inspection.getConcludedAt(),
                inspection.getConcludedBy(),
                inspection.sortedResults().stream()
                        .map(line -> {
                            Criterion criterion = line.criterion();
                            return new InspectionResultView(
                                    line.getLineNo(),
                                    criterion.name(),
                                    criterion.kind(),
                                    criterion.lowerLimit(),
                                    criterion.upperLimit(),
                                    line.getMeasuredValue(),
                                    line.getPassed(),
                                    line.getNote());
                        })
                        .toList(),
                Objects.requireNonNull(inspection.getVersion(), "version"));
    }

    public record InspectionFromReceiptLineRequest(
            @NotNull UUID stockMoveLineId, @NotNull LocalDate inspectedOn) {}

    public record InspectionFromOperationRequest(
            @NotNull UUID operationId, @NotNull LocalDate inspectedOn) {}

    /** Số mẫu theo đơn vị cơ sở; số đạt, không đạt theo {@code uomId} của phiếu. */
    public record InspectionUpdateRequest(
            @NotNull LocalDate inspectedOn,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal sampledQuantity,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal acceptedQuantity,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal rejectedQuantity,
            @Nullable @Size(max = 500) String note,
            @NotNull @Size(max = 100) List<@NotNull @Valid InspectionResultRequest> results) {}

    public record InspectionResultRequest(
            int lineNo,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal measuredValue,
            @Nullable Boolean passed,
            @Nullable @Size(max = 500) String note) {}

    public record InspectionSummaryView(
            UUID id,
            InspectionStage stage,
            UUID itemId,
            @Nullable UUID stockMoveId,
            @Nullable UUID stockMoveLineId,
            @Nullable UUID productionOrderId,
            LocalDate inspectedOn,
            BigDecimal acceptedQuantity,
            BigDecimal rejectedQuantity,
            InspectionStatus status,
            long version) {}

    public record InspectionResultView(
            int lineNo,
            String name,
            CriterionKind kind,
            @Nullable BigDecimal lowerLimit,
            @Nullable BigDecimal upperLimit,
            @Nullable BigDecimal measuredValue,
            @Nullable Boolean passed,
            @Nullable String note) {}

    public record InspectionView(
            UUID id,
            InspectionStage stage,
            UUID inspectionPlanId,
            UUID itemId,
            UUID uomId,
            @Nullable UUID stockMoveId,
            @Nullable UUID stockMoveLineId,
            @Nullable UUID productionOrderId,
            @Nullable UUID operationId,
            LocalDate inspectedOn,
            BigDecimal sampleSize,
            BigDecimal sampledQuantity,
            BigDecimal acceptedQuantity,
            BigDecimal rejectedQuantity,
            @Nullable String note,
            InspectionStatus status,
            @Nullable Instant concludedAt,
            @Nullable UUID concludedBy,
            List<InspectionResultView> results,
            long version) {}
}
