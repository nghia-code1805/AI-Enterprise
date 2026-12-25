package vn.mep.maintenance.internal.plan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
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
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.EquipmentController;
import vn.mep.maintenance.internal.plan.MaintenancePlanService.PlanDetail;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Kế hoạch bảo trì ({@code /api/maintenance-plans}); quyền kiểm ở service. */
@RestController
@Profile("api")
@RequestMapping(MaintenancePlanController.BASE_PATH)
public class MaintenancePlanController {

    static final String BASE_PATH = "/api/maintenance-plans";

    private final MaintenancePlanService service;

    MaintenancePlanController(MaintenancePlanService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<MaintenancePlanView> list(
            @RequestParam(required = false) @Nullable UUID equipmentId,
            @RequestParam(required = false) @Nullable UsageStatus status,
            @SortableBy(
                            value = {"code", "name", "nextDueOn", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(equipmentId, status, pageQuery.toPageable()))
                .map(plan -> view(plan, null));
    }

    @GetMapping("/{id}")
    public ResponseEntity<MaintenancePlanView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<MaintenancePlanView> create(@Valid @RequestBody MaintenancePlanCreateRequest request) {
        PlanDetail created = service.create(
                request.code().strip(), request.equipmentId(), request.content().toContent());
        return ResponseEntity.created(
                        URI.create(BASE_PATH + "/" + created.plan().requireId()))
                .eTag(ETags.of(created.plan()))
                .body(view(created.plan(), created.hoursUsed()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<MaintenancePlanView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody MaintenancePlanUpdateRequest request) {
        return withETag(service.update(
                id, ETags.parseIfMatch(ifMatch), request.content().toContent(), request.status()));
    }

    private static ResponseEntity<MaintenancePlanView> withETag(PlanDetail detail) {
        return ResponseEntity.ok().eTag(ETags.of(detail.plan())).body(view(detail.plan(), detail.hoursUsed()));
    }

    private static MaintenancePlanView view(MaintenancePlan plan, @Nullable BigDecimal hoursUsed) {
        return new MaintenancePlanView(
                plan.requireId(),
                plan.getCode(),
                plan.getName(),
                plan.getEquipmentId(),
                plan.getWorkContent(),
                plan.getIntervalDays(),
                plan.getIntervalHours(),
                plan.getHourSource(),
                plan.getLeadDays(),
                plan.getEstimatedHours(),
                plan.getCycleStartOn(),
                plan.getLastDoneOn(),
                plan.getNextDueOn(),
                hoursUsed,
                plan.getStatus(),
                Objects.requireNonNull(plan.getVersion(), "version"));
    }

    /**
     * Có số ngày, số giờ máy hoặc cả hai. {@code cycleStartOn} là ngày làm gần nhất; {@code nextDueOn} trống thì bằng ngày đó cộng số
     * ngày, có giá trị thì là hạn đặt tay (kiểm định theo luật).
     */
    public record MaintenancePlanContentRequest(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 2000) String workContent,
            @Nullable @Min(1) @Max(3650) Integer intervalDays,

            @Nullable @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4)
            BigDecimal intervalHours,

            @Nullable HourSource hourSource,
            @Nullable @Min(0) @Max(60) Integer leadDays,

            @Nullable @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal estimatedHours,

            @NotNull LocalDate cycleStartOn,
            @Nullable LocalDate nextDueOn) {

        MaintenancePlan.Content toContent() {
            Integer lead = leadDays;
            return new MaintenancePlan.Content(
                    name.strip(),
                    workContent.strip(),
                    intervalDays,
                    intervalHours,
                    hourSource,
                    lead == null ? 0 : lead,
                    estimatedHours,
                    cycleStartOn,
                    nextDueOn);
        }
    }

    public record MaintenancePlanCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = EquipmentController.CODE_PATTERN)
            String code,

            @NotNull UUID equipmentId,
            @NotNull @Valid MaintenancePlanContentRequest content) {}

    public record MaintenancePlanUpdateRequest(
            @NotNull @Valid MaintenancePlanContentRequest content,
            @NotNull UsageStatus status) {}

    /** {@code hoursUsed}: giờ máy đã chạy từ mốc của kỳ; chỉ có khi xem một kế hoạch tính theo giờ. */
    public record MaintenancePlanView(
            UUID id,
            String code,
            String name,
            UUID equipmentId,
            String workContent,
            @Nullable Integer intervalDays,
            @Nullable BigDecimal intervalHours,
            @Nullable HourSource hourSource,
            int leadDays,
            @Nullable BigDecimal estimatedHours,
            LocalDate cycleStartOn,
            @Nullable LocalDate lastDoneOn,
            @Nullable LocalDate nextDueOn,
            @Nullable BigDecimal hoursUsed,
            UsageStatus status,
            long version) {}
}
