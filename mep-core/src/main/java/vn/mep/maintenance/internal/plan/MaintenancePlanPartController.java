package vn.mep.maintenance.internal.plan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.maintenance.internal.part.PartInput;
import vn.mep.maintenance.internal.plan.MaintenancePlanService.PlanParts;
import vn.mep.platform.kernel.ETags;

/** Phụ tùng dự kiến của kế hoạch ({@code /api/maintenance-plans/{id}/parts}); ETag là của kế hoạch, quyền kiểm ở service. */
@RestController
@Profile("api")
@RequestMapping(MaintenancePlanController.BASE_PATH + "/{id}/parts")
public class MaintenancePlanPartController {

    private final MaintenancePlanService service;

    MaintenancePlanPartController(MaintenancePlanService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<MaintenancePlanPartsView> get(@PathVariable UUID id) {
        return withETag(service.parts(id));
    }

    /** Thay cả danh sách. */
    @PutMapping
    public ResponseEntity<MaintenancePlanPartsView> replace(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody MaintenancePartsRequest request) {
        return withETag(
                service.replaceParts(id, ETags.parseIfMatch(ifMatch), request.warehouseId(), request.toInputs()));
    }

    private static ResponseEntity<MaintenancePlanPartsView> withETag(PlanParts parts) {
        return ResponseEntity.ok()
                .eTag(ETags.of(parts.plan()))
                .body(new MaintenancePlanPartsView(
                        parts.plan().getPartsWarehouseId(),
                        parts.lines().stream()
                                .map(line -> new MaintenancePlanPartView(
                                        line.getItemId(), line.getQuantity(), line.getExpenseAccount()))
                                .toList()));
    }

    /** Danh sách phụ tùng của kế hoạch hoặc của phiếu; rỗng thì được bỏ trống kho. */
    public record MaintenancePartsRequest(
            @Nullable UUID warehouseId,
            @NotNull @Size(max = 200) List<@Valid @NotNull MaintenancePartRequest> parts) {

        public List<PartInput> toInputs() {
            return parts.stream()
                    .map(part -> {
                        String account = part.expenseAccountCode();
                        return new PartInput(
                                part.itemId(),
                                part.quantity(),
                                account == null || account.isBlank() ? null : account.strip());
                    })
                    .toList();
        }
    }

    /** {@code quantity} theo đơn vị cơ sở; {@code expenseAccountCode} trống thì gợi ý theo nhóm hàng lúc lập phiếu xuất. */
    public record MaintenancePartRequest(
            @NotNull UUID itemId,

            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4)
            BigDecimal quantity,

            @Nullable @Size(max = 20) String expenseAccountCode) {}

    public record MaintenancePlanPartView(
            UUID itemId, BigDecimal quantity, @Nullable String expenseAccountCode) {}

    public record MaintenancePlanPartsView(@Nullable UUID warehouseId, List<MaintenancePlanPartView> parts) {}
}
