package vn.mep.hr.internal.timeclock;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;

/** Máy chấm công (quyền {@code hr.time-clock:read|create|update}; hai quyền ghi cần đăng nhập hai lớp). */
@Service
public class TimeClockService {

    static final String TOPIC = "hr.time_clock";

    private final TimeClockRepository clocks;
    private final HrLocks locks;
    private final PlatformApi platform;

    TimeClockService(TimeClockRepository clocks, HrLocks locks, PlatformApi platform) {
        this.clocks = clocks;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('hr.time-clock:read')")
    @Transactional(readOnly = true)
    public List<TimeClock> list() {
        return clocks.all();
    }

    @PreAuthorize("hasAuthority('hr.time-clock:read')")
    @Transactional(readOnly = true)
    public TimeClock get(UUID id) {
        return find(id);
    }

    /** @throws BusinessException {@code TIME_CLOCK_CODE_TAKEN} */
    @PreAuthorize("hasAuthority('hr.time-clock:create')")
    @Transactional
    public TimeClock create(String code, String name, @Nullable String location) {
        locks.lock(TOPIC);
        if (clocks.ofCode(code).isPresent()) {
            throw new BusinessException(HrErrorCode.TIME_CLOCK_CODE_TAKEN, "Đã có máy chấm công mang mã " + code + ".");
        }
        return saved(new TimeClock(code, name, location));
    }

    @PreAuthorize("hasAuthority('hr.time-clock:update')")
    @Transactional
    public TimeClock update(
            UUID id, long expectedVersion, String name, @Nullable String location, TimeClockStatus status) {
        TimeClock clock = find(id);
        ETags.requireVersion(clock, expectedVersion);
        clock.change(name, location, status);
        return saved(clock);
    }

    private TimeClock saved(TimeClock clock) {
        TimeClock saved = clocks.saveAndFlush(clock);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private TimeClock find(UUID id) {
        return clocks.findById(id)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy máy chấm công " + id));
    }
}
