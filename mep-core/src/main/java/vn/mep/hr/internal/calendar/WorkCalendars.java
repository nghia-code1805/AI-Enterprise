package vn.mep.hr.internal.calendar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.WorkShift;
import vn.mep.masterdata.MasterDataApi;

/** Lịch, ca và vùng lương cho phần còn lại của {@code hr}. Không kiểm quyền: người gọi đã kiểm quyền của mình. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class WorkCalendars {

    private final PayrollSettingRepository settings;
    private final HolidayRepository holidays;
    private final WageRegionRepository regions;
    private final ShiftRepository shifts;
    private final MasterDataApi masterData;

    WorkCalendars(
            PayrollSettingRepository settings,
            HolidayRepository holidays,
            WageRegionRepository regions,
            ShiftRepository shifts,
            MasterDataApi masterData) {
        this.settings = settings;
        this.holidays = holidays;
        this.regions = regions;
        this.shifts = shifts;
        this.masterData = masterData;
    }

    /** Ca như bảng công cần biết. */
    public record ShiftHours(UUID id, BigDecimal standardHours, BigDecimal nightHours, boolean active) {}

    public PayrollSetting.Content setting() {
        return settings.findCurrent().map(PayrollSetting::content).orElse(PayrollSetting.Content.DEFAULT);
    }

    /** Lịch của khoảng {@code [from, to]}. */
    public WorkCalendar between(LocalDate from, LocalDate to) {
        PayrollSetting.Content setting = setting();
        Set<LocalDate> days =
                holidays.between(from, to).stream().map(Holiday::getHolidayDate).collect(Collectors.toSet());
        return new WorkCalendar(setting.restDays(), days, setting.hoursPerDay());
    }

    public Map<UUID, ShiftHours> shifts() {
        return shifts.all().stream().map(WorkCalendars::hours).collect(Collectors.toMap(ShiftHours::id, s -> s));
    }

    /** Khung giờ của mọi ca, kể cả ca đã ngừng dùng: phân ca cũ vẫn trỏ tới nó. */
    public Map<UUID, ShiftTimes> shiftTimes() {
        return shifts.all().stream().map(WorkCalendars::times).collect(Collectors.toMap(ShiftTimes::id, s -> s));
    }

    /** Khung giờ cho module khác: giờ mở cửa của trung tâm công việc. */
    public List<WorkShift> workShifts(Set<UUID> ids) {
        return shifts.findAllById(ids).stream()
                .map(shift -> {
                    ShiftTimes times = times(shift);
                    return new WorkShift(
                            times.id(),
                            times.code(),
                            times.startMinute(),
                            times.endMinute(),
                            times.breakStart() == null ? null : times.breakStartMinute(),
                            times.breakMinutes(),
                            shift.content().status() == ShiftStatus.ACTIVE);
                })
                .toList();
    }

    public Optional<ShiftHours> defaultShift() {
        return shifts.findDefault().map(WorkCalendars::hours);
    }

    public Optional<UUID> shiftIdByCode(String code) {
        return shifts.ofCode(code).map(Shift::requireId);
    }

    /** Vùng của đơn vị ở {@code date}: khai ở chính nó, không có thì ở cấp trên gần nhất có khai. */
    public Optional<WageRegionCode> regionOf(UUID orgUnitId, LocalDate date) {
        List<WageRegion> effective = regions.all().stream()
                .filter(region -> !region.getEffectiveFrom().isAfter(date))
                .toList();
        Map<UUID, Set<UUID>> within = masterData.orgUnitsWithin(
                effective.stream().map(WageRegion::getOrgUnitId).collect(Collectors.toSet()));
        // Trong các đơn vị bao trùm, cây con nhỏ nhất là cấp gần nhất.
        @Nullable
        UUID nearest = within.entrySet().stream()
                .filter(entry -> entry.getValue().contains(orgUnitId))
                .min(Comparator.comparingInt(entry -> entry.getValue().size()))
                .map(Map.Entry::getKey)
                .orElse(null);
        return effective.stream()
                .filter(region -> region.getOrgUnitId().equals(nearest))
                .max(Comparator.comparing(WageRegion::getEffectiveFrom))
                .map(WageRegion::getRegion);
    }

    private static ShiftTimes times(Shift shift) {
        Shift.Content content = shift.content();
        return new ShiftTimes(
                shift.requireId(),
                shift.getCode(),
                content.startTime(),
                NightHours.lengthMinutes(content.startTime(), content.endTime()),
                content.breakMinutes(),
                content.breakStart(),
                content.standardHours(),
                content.nightHours());
    }

    private static ShiftHours hours(Shift shift) {
        Shift.Content content = shift.content();
        return new ShiftHours(
                shift.requireId(),
                content.standardHours(),
                content.nightHours(),
                content.status() == ShiftStatus.ACTIVE);
    }
}
