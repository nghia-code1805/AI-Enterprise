package vn.mep.maintenance.internal.equipment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Thiết bị và chỉ số giờ máy ({@code /api/equipment}); quyền kiểm ở service. */
@RestController
@Profile("api")
@RequestMapping(EquipmentController.BASE_PATH)
public class EquipmentController {

    static final String BASE_PATH = "/api/equipment";

    /** Mã thiết bị và mã kế hoạch bảo trì. */
    public static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._/-]*$";

    private final EquipmentService service;
    private final MeterService meters;

    EquipmentController(EquipmentService service, MeterService meters) {
        this.service = service;
        this.meters = meters;
    }

    @GetMapping
    public PageResult<EquipmentView> list(
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID workCenterId,
            @RequestParam(required = false) @Nullable UsageStatus status,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(orgUnitId, workCenterId, status, pageQuery.toPageable()))
                .map(EquipmentController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<EquipmentView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<EquipmentView> create(@Valid @RequestBody EquipmentCreateRequest request) {
        Equipment created =
                service.create(request.code().strip(), request.content().toContent());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<EquipmentView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody EquipmentUpdateRequest request) {
        return withETag(service.update(
                id, ETags.parseIfMatch(ifMatch), request.content().toContent(), request.status()));
    }

    @GetMapping("/{id}/meter-readings")
    public PageResult<MeterReadingView> readings(
            @PathVariable UUID id,
            @SortableBy(
                            value = {"readOn", "createdAt"},
                            defaultSort = "readOn,desc")
                    PageQuery pageQuery) {
        return PageResult.of(meters.page(id, pageQuery.toPageable())).map(EquipmentController::view);
    }

    @PostMapping("/{id}/meter-readings")
    public ResponseEntity<MeterReadingView> addReading(
            @PathVariable UUID id, @Valid @RequestBody MeterReadingRequest request) {
        return ResponseEntity.status(201)
                .body(view(meters.add(id, request.readOn(), request.reading(), request.replacedFinal())));
    }

    @PostMapping("/{id}/meter-readings/{readingId}/void")
    public MeterReadingView voidReading(
            @PathVariable UUID id, @PathVariable UUID readingId, @Valid @RequestBody MeterReadingVoidRequest request) {
        return view(meters.markVoided(id, readingId, request.reason().strip()));
    }

    private static ResponseEntity<EquipmentView> withETag(Equipment machine) {
        return ResponseEntity.ok().eTag(ETags.of(machine)).body(view(machine));
    }

    private static EquipmentView view(Equipment machine) {
        return new EquipmentView(
                machine.requireId(),
                machine.getCode(),
                machine.getName(),
                machine.getOrgUnitId(),
                machine.getWorkCenterId(),
                machine.getFixedAssetId(),
                machine.getSerialNo(),
                machine.getInServiceOn(),
                machine.getStatus(),
                Objects.requireNonNull(machine.getVersion(), "version"));
    }

    private static MeterReadingView view(MeterReading reading) {
        return new MeterReadingView(
                reading.requireId(),
                reading.getReadOn(),
                reading.getReading(),
                reading.getReplacedFinal(),
                reading.getTotalHours(),
                reading.getMaintenanceOrderId(),
                reading.getVoidedAt(),
                reading.getVoidReason());
    }

    /** {@code workCenterId} và {@code fixedAssetId} không bắt buộc: xe tải, điều hòa cũng là thiết bị. */
    public record EquipmentContentRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull UUID orgUnitId,
            @Nullable UUID workCenterId,
            @Nullable UUID fixedAssetId,
            @Nullable @Size(max = 100) String serialNo,
            @Nullable LocalDate inServiceOn) {

        Equipment.Content toContent() {
            String serial = serialNo;
            return new Equipment.Content(
                    name.strip(),
                    orgUnitId,
                    workCenterId,
                    fixedAssetId,
                    serial == null || serial.isBlank() ? null : serial.strip(),
                    inServiceOn);
        }
    }

    public record EquipmentCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotNull @Valid EquipmentContentRequest content) {}

    public record EquipmentUpdateRequest(
            @NotNull @Valid EquipmentContentRequest content,
            @NotNull UsageStatus status) {}

    public record EquipmentView(
            UUID id,
            String code,
            String name,
            UUID orgUnitId,
            @Nullable UUID workCenterId,
            @Nullable UUID fixedAssetId,
            @Nullable String serialNo,
            @Nullable LocalDate inServiceOn,
            UsageStatus status,
            long version) {}

    /** Thay đồng hồ thì {@code replacedFinal} là chỉ số cuối của đồng hồ cũ, {@code reading} là chỉ số đầu của đồng hồ mới. */
    public record MeterReadingRequest(
            @NotNull LocalDate readOn,

            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal reading,

            @Nullable @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal replacedFinal) {}

    public record MeterReadingVoidRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    /** {@code totalHours}: giờ cộng dồn từ chỉ số đầu tiên, không mất khi thay đồng hồ. */
    public record MeterReadingView(
            UUID id,
            LocalDate readOn,
            BigDecimal reading,
            @Nullable BigDecimal replacedFinal,
            BigDecimal totalHours,
            @Nullable UUID maintenanceOrderId,
            @Nullable Instant voidedAt,
            @Nullable String voidReason) {}
}
