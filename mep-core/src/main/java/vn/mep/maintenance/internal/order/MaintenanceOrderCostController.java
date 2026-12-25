package vn.mep.maintenance.internal.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.maintenance.internal.order.MaintenanceOrderService.OrderParts;
import vn.mep.maintenance.internal.plan.MaintenancePlanPartController.MaintenancePartsRequest;
import vn.mep.platform.kernel.ETags;

/**
 * Phụ tùng ({@code …/parts}) và dịch vụ thuê ngoài ({@code …/services}) của phiếu bảo trì; quyền kiểm ở service. Số tiền trống khi thiếu
 * {@code inventory.cost:read}.
 */
@RestController
@Profile("api")
@RequestMapping(MaintenanceOrderController.BASE_PATH + "/{id}")
public class MaintenanceOrderCostController {

    private final MaintenanceOrderService service;

    MaintenanceOrderCostController(MaintenanceOrderService service) {
        this.service = service;
    }

    @GetMapping("/parts")
    public ResponseEntity<MaintenanceOrderPartsView> parts(@PathVariable UUID id) {
        return withETag(service.parts(id));
    }

    /** Thay cả danh sách phụ tùng; ETag là của phiếu bảo trì. */
    @PutMapping("/parts")
    public ResponseEntity<MaintenanceOrderPartsView> replaceParts(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody MaintenancePartsRequest request) {
        return withETag(
                service.replaceParts(id, ETags.parseIfMatch(ifMatch), request.warehouseId(), request.toInputs()));
    }

    /** Cả dòng đã gỡ, kèm lý do. */
    @GetMapping("/services")
    public List<MaintenanceOrderServiceView> services(@PathVariable UUID id) {
        return service.services(id).stream()
                .map(MaintenanceOrderCostController::view)
                .toList();
    }

    @PostMapping("/services")
    @ResponseStatus(HttpStatus.CREATED)
    public MaintenanceOrderServiceView attachService(
            @PathVariable UUID id, @Valid @RequestBody MaintenanceOrderServiceRequest request) {
        return view(service.attachService(id, request.invoiceDocNo().strip(), request.invoiceLineNo()));
    }

    @PostMapping("/services/{serviceId}/remove")
    public MaintenanceOrderServiceView removeService(
            @PathVariable UUID id,
            @PathVariable UUID serviceId,
            @Valid @RequestBody MaintenanceOrderServiceRemoveRequest request) {
        return view(service.removeService(id, serviceId, request.reason().strip()));
    }

    private static ResponseEntity<MaintenanceOrderPartsView> withETag(OrderParts parts) {
        boolean cost = OrderCosts.visible();
        return ResponseEntity.ok()
                .eTag(ETags.of(parts.order()))
                .body(new MaintenanceOrderPartsView(
                        parts.order().getPartsWarehouseId(),
                        parts.lines().stream()
                                .map(line -> new MaintenanceOrderPartView(
                                        line.requireId(),
                                        line.getItemId(),
                                        line.getQuantity(),
                                        line.getExpenseAccount(),
                                        line.getIssuedQuantity(),
                                        cost ? line.getIssuedAmount() : null))
                                .toList()));
    }

    private static MaintenanceOrderServiceView view(OrderServiceLine line) {
        return new MaintenanceOrderServiceView(
                line.requireId(),
                line.getInvoiceDocNo(),
                line.getInvoiceLineNo(),
                line.getInvoiceDocDate(),
                line.getDescription(),
                OrderCosts.visible() ? line.getAmount() : null,
                line.getRemovedAt(),
                line.getRemoveReason());
    }

    /** {@code id} là dòng nguồn khi lập phiếu xuất; {@code issuedQuantity} là đã xuất trừ đã đảo. */
    public record MaintenanceOrderPartView(
            UUID id,
            UUID itemId,
            BigDecimal quantity,
            @Nullable String expenseAccountCode,
            BigDecimal issuedQuantity,
            @Nullable BigDecimal issuedAmount) {}

    public record MaintenanceOrderPartsView(@Nullable UUID warehouseId, List<MaintenanceOrderPartView> parts) {}

    /** Số chứng từ của hóa đơn mua dịch vụ (HDMV-…) và số dòng trên đó. */
    public record MaintenanceOrderServiceRequest(
            @NotBlank @Size(max = 30) String invoiceDocNo,
            @Min(1) int invoiceLineNo) {}

    public record MaintenanceOrderServiceRemoveRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    public record MaintenanceOrderServiceView(
            UUID id,
            String invoiceDocNo,
            int invoiceLineNo,
            LocalDate invoiceDocDate,
            String description,
            @Nullable BigDecimal amount,
            @Nullable Instant removedAt,
            @Nullable String removeReason) {}
}
