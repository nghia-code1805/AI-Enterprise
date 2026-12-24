package vn.mep.manufacturing.internal.mrp;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.manufacturing.internal.planning.ProcurementType;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Đề xuất của MRP ({@code /api/mrp-suggestions}); quyền kiểm ở {@link MrpService}. */
@RestController
@Profile("api")
@RequestMapping("/api/mrp-suggestions")
public class MrpSuggestionController {

    private final MrpService service;

    MrpSuggestionController(MrpService service) {
        this.service = service;
    }

    /** Đề xuất còn mở đều của lần chạy sau cùng; {@code status=CONVERTED} xem các đề xuất đã thành chứng từ. */
    @GetMapping
    public PageResult<MrpSuggestionView> list(
            @RequestParam(defaultValue = "OPEN") SuggestionStatus status,
            @RequestParam(required = false) @Nullable ProcurementType kind,
            @SortableBy(
                            value = {"startDate", "needDate", "createdAt"},
                            defaultSort = "startDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.suggestions(status, kind, pageQuery.toPageable()))
                .map(MrpSuggestionController::view);
    }

    /** Chuyển các đề xuất đã chọn thành một đề nghị mua nháp và các lệnh sản xuất nháp. */
    @PostMapping("/convert")
    public MrpConversionView convert(@Valid @RequestBody MrpConversionRequest request) {
        MrpPurchaseRequest purchase = request.purchase();
        MrpProductionRequest production = request.production();
        MrpService.Converted converted = service.convert(new MrpService.Conversion(
                new LinkedHashSet<>(request.suggestionIds()),
                request.docDate(),
                purchase == null ? null : new MrpService.PurchaseTarget(purchase.orgUnitId(), purchase.description()),
                production == null
                        ? null
                        : new MrpService.ProductionTarget(
                                production.orgUnitId(),
                                production.materialWarehouseId(),
                                production.receiptWarehouseId())));
        return new MrpConversionView(converted.requisitionId(), converted.productionOrderIds());
    }

    private static MrpSuggestionView view(MrpSuggestion line) {
        return new MrpSuggestionView(
                line.requireId(),
                line.getMrpRunId(),
                line.getKind(),
                line.getItemId(),
                line.getQuantity(),
                line.getStartDate(),
                line.getNeedDate(),
                line.isLate(),
                line.getPlanDemand(),
                line.getOrderDemand(),
                line.getDependentDemand(),
                line.getStatus(),
                line.getDocumentType(),
                line.getDocumentId());
    }

    /**
     * Một đề xuất. {@code late}: ngày bắt đầu đã qua lúc chạy. Ba trường {@code …Demand} là nhu cầu của ngày cần theo nguồn: kế hoạch, lệnh sản
     * xuất đang mở, lệnh dự kiến của cấp trên.
     */
    public record MrpSuggestionView(
            UUID id,
            UUID mrpRunId,
            ProcurementType kind,
            UUID itemId,
            BigDecimal quantity,
            LocalDate startDate,
            LocalDate needDate,
            boolean late,
            BigDecimal planDemand,
            BigDecimal orderDemand,
            BigDecimal dependentDemand,
            SuggestionStatus status,
            @Nullable String documentType,
            @Nullable UUID documentId) {}

    /** {@code purchase} bắt buộc khi chọn đề xuất mua, {@code production} khi chọn đề xuất làm. */
    public record MrpConversionRequest(
            @NotEmpty @Size(max = 200) List<@NotNull UUID> suggestionIds,
            @NotNull LocalDate docDate,
            @Nullable @Valid MrpPurchaseRequest purchase,
            @Nullable @Valid MrpProductionRequest production) {}

    /** @param orgUnitId bộ phận đề nghị mua */
    public record MrpPurchaseRequest(
            @NotNull UUID orgUnitId,
            @Nullable @Size(max = 1000) String description) {}

    /** @param orgUnitId phân xưởng thực hiện mọi lệnh của lần chuyển đổi này */
    public record MrpProductionRequest(
            @NotNull UUID orgUnitId,
            @NotNull UUID materialWarehouseId,
            @NotNull UUID receiptWarehouseId) {}

    public record MrpConversionView(@Nullable UUID requisitionId, List<UUID> productionOrderIds) {}
}
