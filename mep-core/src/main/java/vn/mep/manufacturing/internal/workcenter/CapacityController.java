package vn.mep.manufacturing.internal.workcenter;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/** Năng lực và ngày riêng của trung tâm công việc; quyền kiểm ở {@link CapacityService}. */
@RestController
@Profile("api")
@RequestMapping(WorkCenterController.BASE_PATH + "/{workCenterId}")
public class CapacityController {

    private final CapacityService service;

    CapacityController(CapacityService service) {
        this.service = service;
    }

    /** Chưa khai năng lực thì 404. */
    @GetMapping("/capacity")
    public ResponseEntity<WorkCenterCapacityView> get(@PathVariable UUID workCenterId) {
        return response(service.get(workCenterId));
    }

    /** Khai hoặc thay cả năng lực, có tác dụng từ hôm nay; lần khai đầu gửi {@code If-Match: "0"}. */
    @PutMapping("/capacity")
    public ResponseEntity<WorkCenterCapacityView> update(
            @PathVariable UUID workCenterId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody WorkCenterCapacityWriteRequest request) {
        return response(service.change(
                workCenterId,
                ETags.parseIfMatch(ifMatch),
                new WorkCenterCapacity.Values(
                        request.machineCount(), request.efficiencyPercent(), request.shiftIds())));
    }

    /** Các ngày riêng trong khoảng, tối đa 366 ngày; ngày không có ở đây thì theo lịch chung. */
    @GetMapping("/days")
    public List<WorkCenterDayView> days(
            @PathVariable UUID workCenterId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.days(workCenterId, from, to).stream()
                .map(CapacityController::view)
                .toList();
    }

    /** Khai hoặc thay ngày riêng; ngày chưa khai thì gửi {@code If-Match: "0"}. */
    @PutMapping("/days/{date}")
    public ResponseEntity<WorkCenterDayView> updateDay(
            @PathVariable UUID workCenterId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody WorkCenterDayWriteRequest request) {
        String note = request.note();
        WorkCenterDay day = service.changeDay(
                workCenterId,
                date,
                ETags.parseIfMatch(ifMatch),
                request.shiftIds(),
                note == null || note.isBlank() ? null : note.strip());
        return ResponseEntity.ok().eTag(ETags.of(day.revision())).body(view(day));
    }

    /** Bỏ ngày riêng: ngày đó trở về lịch chung. */
    @DeleteMapping("/days/{date}")
    public ResponseEntity<Void> removeDay(
            @PathVariable UUID workCenterId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.removeDay(workCenterId, date, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<WorkCenterCapacityView> response(WorkCenterCapacity capacity) {
        WorkCenterCapacity.Values values = capacity.values();
        return ResponseEntity.ok()
                .eTag(ETags.of(capacity.revision()))
                .body(new WorkCenterCapacityView(
                        capacity.getWorkCenterId(),
                        values.machineCount(),
                        values.efficiencyPercent(),
                        values.shiftIds(),
                        capacity.getSince()));
    }

    private static WorkCenterDayView view(WorkCenterDay day) {
        return new WorkCenterDayView(day.getWorkDate(), day.getShiftIds(), day.getNote(), day.revision());
    }

    /** {@code machineCount} là số máy, hoặc số bàn khi làm tay. */
    public record WorkCenterCapacityWriteRequest(
            @NotNull @Min(1) @Max(200) Integer machineCount,

            @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("200") @Digits(integer = 3, fraction = 4)
            BigDecimal efficiencyPercent,

            @NotEmpty @Size(max = CapacityService.MAX_SHIFTS)
            List<@NotNull UUID> shiftIds) {}

    /** {@code since}: ngày khai lần đầu, giờ kế hoạch được chốt từ ngày này. */
    public record WorkCenterCapacityView(
            UUID workCenterId, int machineCount, BigDecimal efficiencyPercent, List<UUID> shiftIds, LocalDate since) {}

    /** {@code shiftIds} rỗng là nghỉ cả ngày. */
    public record WorkCenterDayWriteRequest(
            @NotNull @Size(max = CapacityService.MAX_SHIFTS) List<@NotNull UUID> shiftIds,
            @Nullable @Size(max = 500) String note) {}

    /** {@code revision} là số của {@code If-Match} khi sửa hoặc bỏ ngày này. */
    public record WorkCenterDayView(
            LocalDate date, List<UUID> shiftIds, @Nullable String note, long revision) {}
}
