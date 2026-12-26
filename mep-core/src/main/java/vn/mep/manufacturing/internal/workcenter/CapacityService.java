package vn.mep.manufacturing.internal.workcenter;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.WorkShift;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Năng lực và ngày riêng của trung tâm công việc (LX-1, thiết kế GĐ 5 lát 6 mục 3), quyền {@code manufacturing.work-center:read|update}.
 * Đổi năng lực có tác dụng từ hôm nay; sửa ngày riêng của ngày đã chốt thì giờ kế hoạch của đúng ngày đó được tính lại.
 */
@Service
public class CapacityService {

    static final String TOPIC = "mfg.work_center_capacity";

    /** Một khóa cho mọi thay đổi năng lực và việc chốt giờ, để không ngày nào chốt theo nửa cũ nửa mới. */
    static final String LOCK = TOPIC;

    static final int MAX_SHIFTS = 6;

    private static final int MAX_RANGE_DAYS = 366;
    private static final int MAX_DAYS_AHEAD = 731;

    private final WorkCenterRepository workCenters;
    private final WorkCenterCapacityRepository capacities;
    private final WorkCenterDayRepository days;
    private final CenterCalendars calendars;
    private final CapacityDays capacityDays;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    CapacityService(
            WorkCenterRepository workCenters,
            WorkCenterCapacityRepository capacities,
            WorkCenterDayRepository days,
            CenterCalendars calendars,
            CapacityDays capacityDays,
            ManufacturingLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.workCenters = workCenters;
        this.capacities = capacities;
        this.days = days;
        this.calendars = calendars;
        this.capacityDays = capacityDays;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('manufacturing.work-center:read')")
    @Transactional(readOnly = true)
    public WorkCenterCapacity get(UUID workCenterId) {
        return capacities.findByWorkCenterId(workCenterId).orElseThrow(() -> notDeclared(workCenterId));
    }

    /**
     * Khai hoặc thay cả năng lực; chưa khai thì {@code expectedRevision} là 0.
     *
     * @throws BusinessException {@code CAPACITY_INVALID}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('manufacturing.work-center:update')")
    @Transactional
    public WorkCenterCapacity change(UUID workCenterId, long expectedRevision, WorkCenterCapacity.Values values) {
        locks.lock(LOCK);
        WorkCenter center = workCenters
                .findForShare(workCenterId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy trung tâm công việc " + workCenterId));
        List<FieldViolation> violations = new ArrayList<>();
        if (center.getStatus() != WorkCenterStatus.ACTIVE) {
            violations.add(new FieldViolation("workCenterId", "Trung tâm công việc đã ngừng dùng."));
        }
        List<WorkShift> shifts = shifts(values.shiftIds(), violations);
        if (violations.isEmpty() && CenterCalendar.overlapping(shifts, shifts)) {
            violations.add(
                    new FieldViolation("shiftIds", "Các ca chồng giờ nhau, kể cả ca đêm lấn sang sáng hôm sau."));
        }
        requireValid(violations);
        WorkCenterCapacity capacity =
                capacities.findByWorkCenterId(workCenterId).orElse(null);
        requireRevision(capacity == null ? 0 : capacity.revision(), expectedRevision);
        if (capacity == null) {
            capacity = new WorkCenterCapacity(workCenterId, LocalDate.now(clock));
        } else {
            capacityDays.closePast(capacity);
        }
        capacity.change(values);
        WorkCenterCapacity saved = capacities.saveAndFlush(capacity);
        platform.notifyChange(TOPIC, workCenterId);
        return saved;
    }

    /** Các ngày riêng trong khoảng, tối đa 366 ngày. */
    @PreAuthorize("hasAuthority('manufacturing.work-center:read')")
    @Transactional(readOnly = true)
    public List<WorkCenterDay> days(UUID workCenterId, LocalDate from, LocalDate to) {
        if (to.isBefore(from) || to.isAfter(from.plusDays(MAX_RANGE_DAYS - 1L))) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("to", "Từ ngày đầu tới tối đa 366 ngày.")));
        }
        return days.between(workCenterId, from, to);
    }

    /**
     * Khai hoặc thay ngày riêng; ngày chưa khai thì {@code expectedRevision} là 0.
     *
     * @param shiftIds rỗng là nghỉ cả ngày
     * @throws BusinessException {@code CAPACITY_INVALID}, {@code CONFLICT}, {@code NOT_FOUND} khi trung tâm chưa khai năng lực
     */
    @PreAuthorize("hasAuthority('manufacturing.work-center:update')")
    @Transactional
    public WorkCenterDay changeDay(
            UUID workCenterId, LocalDate date, long expectedRevision, List<UUID> shiftIds, @Nullable String note) {
        locks.lock(LOCK);
        WorkCenterCapacity capacity = get(workCenterId);
        List<FieldViolation> violations = new ArrayList<>();
        if (date.isBefore(capacity.getSince())) {
            violations.add(new FieldViolation(
                    "date",
                    "Trung tâm có năng lực từ ngày " + capacity.getSince() + ", không khai cho ngày trước đó."));
        } else if (date.isAfter(LocalDate.now(clock).plusDays(MAX_DAYS_AHEAD))) {
            violations.add(new FieldViolation("date", "Chỉ khai trước tối đa hai năm."));
        }
        List<WorkShift> shifts = shifts(shiftIds, violations);
        requireValid(violations);
        CenterCalendar around = calendars.of(capacity, date.minusDays(1), date.plusDays(1));
        if (CenterCalendar.overlapping(shifts, around.shiftsOn(date.plusDays(1)))
                || CenterCalendar.overlapping(around.shiftsOn(date.minusDays(1)), shifts)) {
            requireValid(List.of(
                    new FieldViolation("shiftIds", "Các ca chồng giờ nhau hoặc chồng với ca của ngày liền kề.")));
        }
        WorkCenterDay day =
                days.findByWorkCenterIdAndWorkDate(workCenterId, date).orElse(null);
        requireRevision(day == null ? 0 : day.revision(), expectedRevision);
        capacityDays.closePast(capacity);
        if (day == null) {
            day = new WorkCenterDay(workCenterId, date);
        }
        day.change(shiftIds, note);
        WorkCenterDay saved = days.saveAndFlush(day);
        capacityDays.recalculate(capacity, date);
        platform.notifyChange(TOPIC, workCenterId);
        return saved;
    }

    /** Bỏ ngày riêng: ngày đó trở về lịch chung. */
    @PreAuthorize("hasAuthority('manufacturing.work-center:update')")
    @Transactional
    public void removeDay(UUID workCenterId, LocalDate date, long expectedRevision) {
        locks.lock(LOCK);
        WorkCenterCapacity capacity = get(workCenterId);
        WorkCenterDay day = days.findByWorkCenterIdAndWorkDate(workCenterId, date)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Ngày " + date + " chưa khai riêng cho trung tâm này."));
        requireRevision(day.revision(), expectedRevision);
        capacityDays.closePast(capacity);
        days.delete(day);
        days.flush();
        capacityDays.recalculate(capacity, date);
        platform.notifyChange(TOPIC, workCenterId);
    }

    private List<WorkShift> shifts(List<UUID> ids, List<FieldViolation> violations) {
        if (new HashSet<>(ids).size() < ids.size()) {
            violations.add(new FieldViolation("shiftIds", "Có ca bị chọn hai lần."));
            return List.of();
        }
        Map<UUID, WorkShift> found = calendars.shifts(new HashSet<>(ids));
        List<WorkShift> shifts = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            WorkShift shift = found.get(ids.get(i));
            String field = "shiftIds[" + i + "]";
            if (shift == null || !shift.active()) {
                violations.add(new FieldViolation(field, "Ca không có hoặc đã ngừng dùng."));
            } else if (shift.breakMinutes() > 0 && shift.breakStartMinute() == null) {
                violations.add(new FieldViolation(
                        field, "Ca " + shift.code() + " có nghỉ giữa giờ mà chưa khai giờ bắt đầu nghỉ."));
            } else {
                shifts.add(shift);
            }
        }
        return shifts;
    }

    private static void requireRevision(long actual, long expected) {
        if (actual != expected) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Dữ liệu đã đổi; tải lại rồi thử lại.");
        }
    }

    private static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.CAPACITY_INVALID,
                    "Năng lực trung tâm công việc có " + violations.size() + " lỗi.",
                    violations);
        }
    }

    private static BusinessException notDeclared(UUID workCenterId) {
        return new BusinessException(
                CommonErrorCode.NOT_FOUND, "Trung tâm công việc " + workCenterId + " chưa khai năng lực.");
    }
}
