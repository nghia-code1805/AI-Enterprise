package vn.mep.maintenance.internal.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.maintenance.internal.order.MaintenanceOrderService.Completion;
import vn.mep.maintenance.internal.order.MaintenanceOrderService.Filter;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Phiếu bảo trì ({@code /api/maintenance-orders}); quyền kiểm ở service. */
@RestController
@Profile("api")
@RequestMapping(MaintenanceOrderController.BASE_PATH)
public class MaintenanceOrderController {

    static final String BASE_PATH = "/api/maintenance-orders";

    private final MaintenanceOrderService service;
    private final OrderCosts costs;

    MaintenanceOrderController(MaintenanceOrderService service, OrderCosts costs) {
        this.service = service;
        this.costs = costs;
    }

    @GetMapping
    public PageResult<MaintenanceOrderView> list(
            @RequestParam(required = false) @Nullable UUID equipmentId,
            @RequestParam(required = false) @Nullable UUID planId,
            @RequestParam(required = false) @Nullable MaintenanceOrderKind kind,
            @RequestParam(required = false) @Nullable MaintenanceOrderStatus status,
            @RequestParam(defaultValue = "false") boolean overdue,
            @SortableBy(
                            value = {"code", "dueOn", "plannedOn", "createdAt"},
                            defaultSort = "code,desc")
                    PageQuery pageQuery) {
        return PageResult.of(
                        service.page(new Filter(equipmentId, planId, kind, status, overdue), pageQuery.toPageable()))
                .map(order -> view(order, null));
    }

    @GetMapping("/{id}")
    public ResponseEntity<MaintenanceOrderView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Có {@code planId} thì lập sớm phiếu của kỳ này; có {@code equipmentId} thì là phiếu sửa chữa. */
    @PostMapping
    public ResponseEntity<MaintenanceOrderView> create(@Valid @RequestBody MaintenanceOrderCreateRequest request) {
        UUID planId = request.planId();
        UUID equipmentId = request.equipmentId();
        String description = request.description();
        MaintenanceOrder created;
        if (planId != null && equipmentId == null && description == null && request.estimatedHours() == null) {
            created = service.createFromPlan(planId, request.plannedOn());
        } else if (planId == null && equipmentId != null && description != null && !description.isBlank()) {
            created = service.createRepair(
                    equipmentId,
                    new MaintenanceOrder.Content(description.strip(), request.plannedOn(), request.estimatedHours()));
        } else {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lập từ kế hoạch thì chỉ gửi planId và ngày dự kiến; phiếu sửa chữa thì gửi equipmentId và description.",
                    List.of(new FieldViolation("planId", "Chọn kế hoạch, hoặc chọn thiết bị và ghi việc phải làm.")));
        }
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created, costs.visibleCost(created.requireId())));
    }

    @PutMapping("/{id}")
    public ResponseEntity<MaintenanceOrderView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody MaintenanceOrderUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                new MaintenanceOrder.Content(
                        request.description().strip(), request.plannedOn(), request.estimatedHours())));
    }

    @PostMapping("/{id}/complete")
    public ResponseEntity<MaintenanceOrderView> complete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody MaintenanceOrderCompleteRequest request) {
        return withETag(service.complete(
                id,
                ETags.parseIfMatch(ifMatch),
                new Completion(
                        request.doneOn(), request.workDone().strip(), request.laborHours(), request.meterReading())));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<MaintenanceOrderView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody MaintenanceOrderCancelRequest request) {
        return withETag(
                service.cancel(id, ETags.parseIfMatch(ifMatch), request.reason().strip()));
    }

    /** Sửa chữa lớn: ghi số chứng từ 242 hoặc ghi tăng do kế toán lập; trống là xóa. */
    @PutMapping("/{id}/capital-document")
    public ResponseEntity<MaintenanceOrderView> capitalDocument(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody MaintenanceOrderCapitalDocumentRequest request) {
        String docNo = request.docNo();
        return withETag(service.capitalDocument(
                id, ETags.parseIfMatch(ifMatch), docNo == null || docNo.isBlank() ? null : docNo.strip()));
    }

    private ResponseEntity<MaintenanceOrderView> withETag(MaintenanceOrder order) {
        return ResponseEntity.ok().eTag(ETags.of(order)).body(view(order, costs.visibleCost(order.requireId())));
    }

    private static MaintenanceOrderView view(MaintenanceOrder order, OrderCosts.@Nullable Cost cost) {
        return new MaintenanceOrderView(
                order.requireId(),
                order.getCode(),
                order.getKind(),
                order.getEquipmentId(),
                order.getMaintenancePlanId(),
                order.getDueOn(),
                order.getDueReason(),
                order.getPlannedOn(),
                order.getEstimatedHours(),
                order.getDescription(),
                order.getStatus(),
                order.getDoneOn(),
                order.getWorkDone(),
                order.getLaborHours(),
                order.getCancelReason(),
                order.getClosedAt(),
                order.getClosedBy(),
                order.getPartsWarehouseId(),
                order.getCapitalDocNo(),
                cost == null ? null : new MaintenanceOrderCostView(cost.parts(), cost.services(), cost.total()),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    public record MaintenanceOrderCreateRequest(
            @Nullable UUID planId,
            @Nullable UUID equipmentId,
            @Nullable @Size(max = 2000) String description,
            @Nullable LocalDate plannedOn,

            @Nullable @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal estimatedHours) {}

    public record MaintenanceOrderUpdateRequest(
            @NotBlank @Size(max = 2000) String description,
            @Nullable LocalDate plannedOn,

            @Nullable @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal estimatedHours) {}

    /** {@code laborHours} là giờ công của thợ, chỉ để xem; {@code meterReading} là chỉ số đồng hồ ngày làm xong. */
    public record MaintenanceOrderCompleteRequest(
            @NotNull LocalDate doneOn,
            @NotBlank @Size(max = 2000) String workDone,

            @Nullable @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal laborHours,

            @Nullable @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal meterReading) {}

    public record MaintenanceOrderCancelRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    public record MaintenanceOrderCapitalDocumentRequest(
            @Nullable @Size(max = 50) String docNo) {}

    /** Phụ tùng đã xuất và dịch vụ đã gắn, trước thuế; không gồm tiền công thợ trong doanh nghiệp. */
    public record MaintenanceOrderCostView(BigDecimal parts, BigDecimal services, BigDecimal total) {}

    /** {@code cost} trống ở danh sách và khi thiếu quyền {@code inventory.cost:read}. */
    public record MaintenanceOrderView(
            UUID id,
            String code,
            MaintenanceOrderKind kind,
            UUID equipmentId,
            @Nullable UUID maintenancePlanId,
            @Nullable LocalDate dueOn,
            @Nullable MaintenanceDueReason dueReason,
            @Nullable LocalDate plannedOn,
            @Nullable BigDecimal estimatedHours,
            String description,
            MaintenanceOrderStatus status,
            @Nullable LocalDate doneOn,
            @Nullable String workDone,
            @Nullable BigDecimal laborHours,
            @Nullable String cancelReason,
            @Nullable Instant closedAt,
            @Nullable UUID closedBy,
            @Nullable UUID partsWarehouseId,
            @Nullable String capitalDocNo,
            @Nullable MaintenanceOrderCostView cost,
            long version) {}
}
