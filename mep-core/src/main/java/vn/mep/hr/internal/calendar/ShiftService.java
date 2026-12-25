package vn.mep.hr.internal.calendar;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/** Ca làm việc (quyền {@code hr.setting:read|update}). Đổi ca không sửa giờ của bảng công đã lập. */
@Service
public class ShiftService {

    private static final String LOCK = "hr.shift";

    private final ShiftRepository shifts;
    private final WorkCalendars calendars;
    private final HrLocks locks;
    private final PlatformApi platform;

    ShiftService(ShiftRepository shifts, WorkCalendars calendars, HrLocks locks, PlatformApi platform) {
        this.shifts = shifts;
        this.calendars = calendars;
        this.locks = locks;
        this.platform = platform;
    }

    /** Nội dung nhập; {@code nightHours} trống thì tính từ giờ vào, giờ ra. */
    public record ShiftInput(
            String name,
            LocalTime startTime,
            LocalTime endTime,
            int breakMinutes,
            @Nullable LocalTime breakStart,
            BigDecimal standardHours,
            @Nullable BigDecimal nightHours,
            boolean defaultShift,
            ShiftStatus status) {}

    @PreAuthorize("hasAuthority('hr.setting:read')")
    @Transactional(readOnly = true)
    public List<Shift> list() {
        return shifts.all();
    }

    @PreAuthorize("hasAuthority('hr.setting:read')")
    @Transactional(readOnly = true)
    public Shift get(UUID id) {
        return find(id);
    }

    /** @throws BusinessException {@code SHIFT_CODE_TAKEN}, {@code SETTING_INVALID} */
    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public Shift create(String code, ShiftInput input) {
        locks.lock(LOCK);
        if (shifts.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(HrErrorCode.SHIFT_CODE_TAKEN, "Mã ca \"" + code + "\" đã có.");
        }
        Shift.Content content = content(input);
        requireOnlyDefault(content, null);
        return saved(new Shift(code, content));
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code SETTING_INVALID} */
    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public Shift update(UUID id, long expectedVersion, ShiftInput input) {
        locks.lock(LOCK);
        Shift shift = find(id);
        ETags.requireVersion(shift, expectedVersion);
        Shift.Content content = content(input);
        requireOnlyDefault(content, id);
        shift.change(content);
        return saved(shift);
    }

    private Shift.Content content(ShiftInput input) {
        List<FieldViolation> violations = new ArrayList<>();
        int length = NightHours.lengthMinutes(input.startTime(), input.endTime());
        BigDecimal hoursPerDay = calendars.setting().hoursPerDay();
        if (input.breakMinutes() >= length) {
            violations.add(new FieldViolation("breakMinutes", "Nghỉ giữa ca phải ngắn hơn ca."));
        } else if (input.breakStart() != null
                && (input.breakMinutes() == 0
                        || ShiftTimes.offset(input.startTime(), input.breakStart()) + input.breakMinutes() > length)) {
            violations.add(new FieldViolation(
                    "breakStart", "Chỉ khai khi ca có nghỉ giữa ca, và cả quãng nghỉ phải nằm trong ca."));
        }
        if (!CalendarService.positiveUpTo(input.standardHours(), hoursPerDay)) {
            violations.add(new FieldViolation(
                    "standardHours",
                    "Lớn hơn 0, không quá giờ chuẩn mỗi ngày ("
                            + hoursPerDay.stripTrailingZeros().toPlainString()
                            + "); phần còn lại của ca dài là giờ làm thêm."));
        } else if (input.standardHours().multiply(BigDecimal.valueOf(60)).compareTo(BigDecimal.valueOf(length)) > 0) {
            violations.add(new FieldViolation("standardHours", "Không dài hơn thời gian từ giờ vào đến giờ ra."));
        }
        BigDecimal night = NightHours.within(input.startTime(), input.endTime());
        BigDecimal most = night.min(input.standardHours());
        BigDecimal given = input.nightHours();
        if (given != null
                && (given.signum() < 0
                        || given.compareTo(most) > 0
                        || given.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE)) {
            violations.add(new FieldViolation(
                    "nightHours",
                    "Từ 0 đến " + most.stripTrailingZeros().toPlainString()
                            + " giờ: phần của ca nằm trong 22:00–06:00, không quá giờ chuẩn."));
        }
        if (input.defaultShift() && input.status() != ShiftStatus.ACTIVE) {
            violations.add(new FieldViolation("defaultShift", "Ca đã ngừng dùng thì không là ca mặc định."));
        }
        CalendarService.requireValid(violations);
        return new Shift.Content(
                input.name(),
                input.startTime(),
                input.endTime(),
                input.breakMinutes(),
                input.breakStart(),
                input.standardHours(),
                given == null ? most : given,
                input.defaultShift(),
                input.status());
    }

    private void requireOnlyDefault(Shift.Content content, @Nullable UUID self) {
        if (!content.defaultShift()) {
            return;
        }
        shifts.findDefault().filter(other -> !other.requireId().equals(self)).ifPresent(other -> {
            throw new BusinessException(
                    HrErrorCode.SETTING_INVALID,
                    "Thiết lập không hợp lệ.",
                    List.of(new FieldViolation(
                            "defaultShift",
                            "Ca " + other.getCode() + " đang là ca mặc định; bỏ mặc định ở ca đó trước.")));
        });
    }

    private Shift saved(Shift shift) {
        Shift saved = shifts.saveAndFlush(shift);
        platform.notifyChange(CalendarService.TOPIC, saved.requireId());
        return saved;
    }

    private Shift find(UUID id) {
        return shifts.findById(id).orElseThrow(() -> CalendarService.notFound("ca làm việc", id));
    }
}
