package vn.mep.hr.internal.calendar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BaseEntity;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Thiết lập chấm công và lương, ngày lễ, vùng lương (quyền {@code hr.setting:read|update}). Đổi lịch không sửa bảng công đã duyệt: mỗi
 * dòng bảng công giữ loại ngày của nó.
 */
@Service
public class CalendarService {

    /** Chủ đề change feed của mọi phần thiết lập. */
    static final String TOPIC = "hr.setting";

    private static final BigDecimal HOURS_IN_DAY = BigDecimal.valueOf(24);
    private static final BigDecimal MAX_DAYS = BigDecimal.valueOf(31);

    private final PayrollSettingRepository settings;
    private final HolidayRepository holidays;
    private final WageRegionRepository regions;
    private final OrgUnitDirectory orgUnits;
    private final HrLocks locks;
    private final PlatformApi platform;

    CalendarService(
            PayrollSettingRepository settings,
            HolidayRepository holidays,
            WageRegionRepository regions,
            OrgUnitDirectory orgUnits,
            HrLocks locks,
            PlatformApi platform) {
        this.settings = settings;
        this.holidays = holidays;
        this.regions = regions;
        this.orgUnits = orgUnits;
        this.locks = locks;
        this.platform = platform;
    }

    /** Thiết lập hiện tại và phiên bản; 0 khi chưa lưu lần nào. */
    public record CurrentSetting(PayrollSetting.Content content, long version) {}

    @PreAuthorize("hasAuthority('hr.setting:read')")
    @Transactional(readOnly = true)
    public CurrentSetting setting() {
        return settings.findCurrent()
                .map(CalendarService::current)
                .orElse(new CurrentSetting(PayrollSetting.Content.DEFAULT, 0));
    }

    /** @throws BusinessException {@code SETTING_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public CurrentSetting changeSetting(long expectedVersion, PayrollSetting.Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.restDays().size() > 6) {
            violations.add(new FieldViolation("restDays", "Mỗi tuần phải còn ít nhất một ngày làm việc."));
        }
        if (!positiveUpTo(content.hoursPerDay(), HOURS_IN_DAY)) {
            violations.add(new FieldViolation("hoursPerDay", "Lớn hơn 0, tối đa 24, tối đa bốn chữ số lẻ."));
        }
        BigDecimal fixed = content.fixedStandardDays();
        if (content.standardDaysMode() == StandardDaysMode.CALENDAR) {
            if (fixed != null) {
                violations.add(new FieldViolation("fixedStandardDays", "Để trống khi lấy công chuẩn theo lịch."));
            }
        } else if (fixed == null || !positiveUpTo(fixed, MAX_DAYS)) {
            violations.add(new FieldViolation("fixedStandardDays", "Cần số ngày lớn hơn 0, tối đa 31, bốn chữ số lẻ."));
        }
        requireValid(violations);
        locks.lock(TOPIC);
        PayrollSetting setting = settings.findCurrent().orElse(null);
        if (setting == null) {
            if (expectedVersion != 0) {
                throw new BusinessException(CommonErrorCode.CONFLICT, "Thiết lập đã đổi; tải lại rồi thử lại.");
            }
            setting = new PayrollSetting(content);
        } else {
            ETags.requireVersion(setting, expectedVersion);
            setting.change(content);
        }
        PayrollSetting saved = settings.saveAndFlush(setting);
        platform.notifyChange(TOPIC, saved.requireId());
        return current(saved);
    }

    @PreAuthorize("hasAuthority('hr.setting:read')")
    @Transactional(readOnly = true)
    public List<Holiday> holidays(int year) {
        return holidays.between(
                Year.of(year).atDay(1), Year.of(year).atMonth(12).atEndOfMonth());
    }

    /** @throws BusinessException {@code SETTING_INVALID} khi ngày đã có */
    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public Holiday addHoliday(LocalDate date, String name) {
        locks.lock(TOPIC);
        if (holidays.existsByHolidayDate(date)) {
            throw invalid("holidayDate", "Ngày này đã là ngày lễ.");
        }
        Holiday saved = holidays.saveAndFlush(new Holiday(date, name));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public void removeHoliday(UUID id, long expectedVersion) {
        Holiday holiday = holidays.findById(id).orElseThrow(() -> notFound("ngày lễ", id));
        requireVersion(holiday, expectedVersion);
        holidays.delete(holiday);
        holidays.flush();
        platform.notifyChange(TOPIC, id);
    }

    @PreAuthorize("hasAuthority('hr.setting:read')")
    @Transactional(readOnly = true)
    public List<WageRegion> wageRegions() {
        return regions.all();
    }

    /** @throws BusinessException {@code SETTING_INVALID} khi đơn vị không dùng được hoặc đã khai vùng từ đúng ngày đó */
    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public WageRegion addWageRegion(UUID orgUnitId, WageRegionCode region, LocalDate effectiveFrom) {
        locks.lock(TOPIC);
        if (!orgUnits.existsActive(orgUnitId)) {
            throw invalid("orgUnitId", "Đơn vị không có hoặc đã ngừng dùng.");
        }
        if (regions.existsByOrgUnitIdAndEffectiveFrom(orgUnitId, effectiveFrom)) {
            throw invalid("effectiveFrom", "Đơn vị đã khai vùng từ ngày này; xóa dòng cũ rồi thêm lại.");
        }
        WageRegion saved = regions.saveAndFlush(new WageRegion(orgUnitId, region, effectiveFrom));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    @PreAuthorize("hasAuthority('hr.setting:update')")
    @Transactional
    public void removeWageRegion(UUID id, long expectedVersion) {
        WageRegion region = regions.findById(id).orElseThrow(() -> notFound("vùng lương", id));
        requireVersion(region, expectedVersion);
        regions.delete(region);
        regions.flush();
        platform.notifyChange(TOPIC, id);
    }

    private static void requireVersion(BaseEntity entity, long expectedVersion) {
        ETags.requireVersion(entity, expectedVersion);
    }

    static boolean positiveUpTo(BigDecimal value, BigDecimal max) {
        return value.signum() > 0
                && value.compareTo(max) <= 0
                && value.stripTrailingZeros().scale() <= Amounts.QUANTITY_SCALE;
    }

    static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(HrErrorCode.SETTING_INVALID, "Thiết lập không hợp lệ.", violations);
        }
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                HrErrorCode.SETTING_INVALID, "Thiết lập không hợp lệ.", List.of(new FieldViolation(field, message)));
    }

    static BusinessException notFound(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }

    private static CurrentSetting current(PayrollSetting setting) {
        return new CurrentSetting(setting.content(), Objects.requireNonNull(setting.getVersion(), "version"));
    }
}
