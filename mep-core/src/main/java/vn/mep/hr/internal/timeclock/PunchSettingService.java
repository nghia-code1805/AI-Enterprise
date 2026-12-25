package vn.mep.hr.internal.timeclock;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Cách suy ra công từ lượt quẹt (quyền {@code hr.setting:read|update}). Đổi số không sửa bảng công đang có: điền lại thì mới tính lại. */
@Service
public class PunchSettingService {

    static final String TOPIC = "hr.punch_setting";

    private static final Set<Integer> STEPS = Set.of(1, 5, 10, 15, 30);

    private final PunchSettingRepository settings;
    private final HrLocks locks;
    private final PlatformApi platform;

    PunchSettingService(PunchSettingRepository settings, HrLocks locks, PlatformApi platform) {
        this.settings = settings;
        this.locks = locks;
        this.platform = platform;
    }

    /** Số đang áp dụng và phiên bản; 0 khi chưa lưu lần nào. */
    public record Current(PunchSetting.Content content, long version) {}

    @PreAuthorize("hasAuthority('hr.setting:read')")
    @Transactional(readOnly = true)
    public Current current() {
        return settings.findCurrent()
                .map(PunchSettingService::view)
                .orElse(new Current(PunchSetting.Content.DEFAULT, 0));
    }

    /** @throws BusinessException {@code SETTING_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public Current change(long expectedVersion, PunchSetting.Content content) {
        if (!STEPS.contains(content.roundingMinutes())) {
            throw new BusinessException(
                    HrErrorCode.SETTING_INVALID,
                    "Thiết lập không hợp lệ.",
                    List.of(new FieldViolation("roundingMinutes", "Chỉ nhận 1, 5, 10, 15 hoặc 30 phút.")));
        }
        locks.lock(TOPIC);
        PunchSetting setting = settings.findCurrent().orElse(null);
        if (expectedVersion != (setting == null ? 0 : versionOf(setting))) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Thiết lập đã đổi; tải lại rồi thử lại.");
        }
        if (setting == null) {
            setting = new PunchSetting(content);
        } else {
            setting.change(content);
        }
        PunchSetting saved = settings.saveAndFlush(setting);
        platform.notifyChange(TOPIC, saved.requireId());
        return view(saved);
    }

    private static Current view(PunchSetting setting) {
        return new Current(setting.content(), versionOf(setting));
    }

    /** Từ 1, để hai người cùng khai lần đầu không ghi đè nhau: 0 là chưa lưu lần nào. */
    private static long versionOf(PunchSetting setting) {
        return Objects.requireNonNull(setting.getVersion(), "version") + 1;
    }
}
