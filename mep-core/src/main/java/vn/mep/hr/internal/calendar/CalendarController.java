package vn.mep.hr.internal.calendar;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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

/**
 * Thiết lập chấm công và lương ({@code /api/payroll-settings}), ngày lễ ({@code /api/holidays}), vùng lương tối thiểu
 * ({@code /api/wage-regions}); quyền kiểm ở {@link CalendarService}.
 */
@RestController
@Profile("api")
@RequestMapping("/api")
public class CalendarController {

    private final CalendarService service;

    CalendarController(CalendarService service) {
        this.service = service;
    }

    @GetMapping("/payroll-settings")
    public ResponseEntity<PayrollSettingView> setting() {
        return settingView(service.setting());
    }

    @PutMapping("/payroll-settings")
    public ResponseEntity<PayrollSettingView> changeSetting(
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PayrollSettingRequest request) {
        return settingView(service.changeSetting(
                ETags.parseIfMatch(ifMatch),
                new PayrollSetting.Content(
                        request.restDays(),
                        request.hoursPerDay(),
                        request.standardDaysMode(),
                        request.fixedStandardDays(),
                        request.reducedAccidentRate(),
                        request.extendedOvertime())));
    }

    @GetMapping("/holidays")
    public List<HolidayView> holidays(@RequestParam @Min(2000) @Max(2999) int year) {
        return service.holidays(year).stream().map(CalendarController::view).toList();
    }

    @PostMapping("/holidays")
    public ResponseEntity<HolidayView> addHoliday(@Valid @RequestBody HolidayRequest request) {
        Holiday holiday =
                service.addHoliday(request.holidayDate(), request.name().strip());
        return ResponseEntity.created(URI.create("/api/holidays/" + holiday.requireId()))
                .eTag(ETags.of(holiday))
                .body(view(holiday));
    }

    @DeleteMapping("/holidays/{id}")
    public ResponseEntity<Void> removeHoliday(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.removeHoliday(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/wage-regions")
    public List<WageRegionView> wageRegions() {
        return service.wageRegions().stream().map(CalendarController::view).toList();
    }

    @PostMapping("/wage-regions")
    public ResponseEntity<WageRegionView> addWageRegion(@Valid @RequestBody WageRegionRequest request) {
        WageRegion region = service.addWageRegion(request.orgUnitId(), request.region(), request.effectiveFrom());
        return ResponseEntity.created(URI.create("/api/wage-regions/" + region.requireId()))
                .eTag(ETags.of(region))
                .body(view(region));
    }

    @DeleteMapping("/wage-regions/{id}")
    public ResponseEntity<Void> removeWageRegion(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.removeWageRegion(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<PayrollSettingView> settingView(CalendarService.CurrentSetting current) {
        PayrollSetting.Content content = current.content();
        return ResponseEntity.ok()
                .eTag("\"" + current.version() + "\"")
                .body(new PayrollSettingView(
                        content.restDays().stream().sorted().toList(),
                        content.hoursPerDay(),
                        content.standardDaysMode(),
                        content.fixedStandardDays(),
                        content.reducedAccidentRate(),
                        content.extendedOvertime(),
                        current.version()));
    }

    private static HolidayView view(Holiday holiday) {
        return new HolidayView(
                holiday.requireId(),
                holiday.getHolidayDate(),
                holiday.getName(),
                Objects.requireNonNull(holiday.getVersion(), "version"));
    }

    private static WageRegionView view(WageRegion region) {
        return new WageRegionView(
                region.requireId(),
                region.getOrgUnitId(),
                region.getRegion(),
                region.getEffectiveFrom(),
                Objects.requireNonNull(region.getVersion(), "version"));
    }

    public record PayrollSettingRequest(
            @NotNull Set<@NotNull DayOfWeek> restDays,
            @NotNull BigDecimal hoursPerDay,
            @NotNull StandardDaysMode standardDaysMode,
            @Nullable BigDecimal fixedStandardDays,
            boolean reducedAccidentRate,
            boolean extendedOvertime) {}

    public record PayrollSettingView(
            List<DayOfWeek> restDays,
            BigDecimal hoursPerDay,
            StandardDaysMode standardDaysMode,
            @Nullable BigDecimal fixedStandardDays,
            boolean reducedAccidentRate,
            boolean extendedOvertime,
            long version) {}

    public record HolidayRequest(
            @NotNull LocalDate holidayDate,
            @NotBlank @Size(max = 200) String name) {}

    public record HolidayView(UUID id, LocalDate holidayDate, String name, long version) {}

    public record WageRegionRequest(
            @NotNull UUID orgUnitId,
            @NotNull WageRegionCode region,
            @NotNull LocalDate effectiveFrom) {}

    public record WageRegionView(
            UUID id, UUID orgUnitId, WageRegionCode region, LocalDate effectiveFrom, long version) {}
}
