package vn.mep.manufacturing.internal.workcenter;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.HrApi;
import vn.mep.hr.WorkShift;

/** Dựng lịch mở cửa của trung tâm từ ca, ngày nghỉ của {@code hr} và ngày riêng. Không kiểm quyền: người gọi đã kiểm. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class CenterCalendars {

    private final WorkCenterCapacityRepository capacities;
    private final WorkCenterDayRepository days;
    private final HrApi hr;

    CenterCalendars(WorkCenterCapacityRepository capacities, WorkCenterDayRepository days, HrApi hr) {
        this.capacities = capacities;
        this.days = days;
        this.hr = hr;
    }

    /** Lịch đủ dùng cho các ca bắt đầu trong {@code [from, to]}; trống khi trung tâm chưa khai năng lực. */
    public Optional<CenterCalendar> of(UUID workCenterId, LocalDate from, LocalDate to) {
        return capacities.findByWorkCenterId(workCenterId).map(capacity -> of(capacity, from, to));
    }

    /** Năng lực và lịch của mọi trung tâm đang dùng đã khai năng lực, xếp theo mã; để xếp lịch xưởng. */
    public List<Declared> active(LocalDate from, LocalDate to) {
        return capacities.ofActiveCenters().stream()
                .map(row -> new Declared(row.code(), row.capacity(), of(row.capacity(), from, to)))
                .toList();
    }

    /** Một trung tâm đã khai năng lực. */
    public record Declared(String code, WorkCenterCapacity capacity, CenterCalendar calendar) {}

    CenterCalendar of(WorkCenterCapacity capacity, LocalDate from, LocalDate to) {
        List<WorkCenterDay> own = days.between(capacity.getWorkCenterId(), from, to);
        Set<UUID> ids = new HashSet<>(capacity.values().shiftIds());
        own.forEach(day -> ids.addAll(day.getShiftIds()));
        Map<UUID, WorkShift> shifts = shifts(ids);
        Map<LocalDate, List<WorkShift>> ownDays = new HashMap<>();
        own.forEach(day -> ownDays.put(day.getWorkDate(), pick(shifts, day.getShiftIds())));
        return new CenterCalendar(pick(shifts, capacity.values().shiftIds()), ownDays, hr.daysOff(from, to));
    }

    Map<UUID, WorkShift> shifts(Set<UUID> ids) {
        return hr.workShifts(ids).stream().collect(Collectors.toMap(WorkShift::id, Function.identity()));
    }

    private static List<WorkShift> pick(Map<UUID, WorkShift> shifts, List<UUID> ids) {
        return ids.stream().map(shifts::get).filter(Objects::nonNull).toList();
    }
}
