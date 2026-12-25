package vn.mep.hr.internal.timeclock;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Thẻ chấm công (quyền {@code hr.time-card:read|create|update}); thao tác ghi kiểm phạm vi theo đơn vị của nhân viên. Một mã thẻ một ngày
 * chỉ thuộc một người, kiểm dưới một khóa theo tenant.
 */
@Service
public class TimeCardService {

    static final String TOPIC = "hr.time_card";

    private static final String CREATE = "hr.time-card:create";
    private static final String UPDATE = "hr.time-card:update";
    private static final Pattern CARD_NO = Pattern.compile("[A-Z0-9._-]{1,50}");

    private final TimeCardRepository cards;
    private final StaffDirectory staff;
    private final MasterDataApi masterData;
    private final HrLocks locks;
    private final PlatformApi platform;

    TimeCardService(
            TimeCardRepository cards,
            StaffDirectory staff,
            MasterDataApi masterData,
            HrLocks locks,
            PlatformApi platform) {
        this.cards = cards;
        this.staff = staff;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
    }

    /** Mã thẻ dạng chuẩn (bỏ khoảng trắng hai đầu, chữ hoa, giữ số 0 ở đầu); trống khi có ký tự lạ hoặc quá dài. */
    static @Nullable String normalized(String raw) {
        String value = raw.strip().toUpperCase(Locale.ROOT);
        return CARD_NO.matcher(value).matches() ? value : null;
    }

    @PreAuthorize("hasAuthority('hr.time-card:read')")
    @Transactional(readOnly = true)
    public Page<TimeCard> page(@Nullable UUID employeeId, Pageable pageable) {
        return cards.search(employeeId, pageable);
    }

    @PreAuthorize("hasAuthority('hr.time-card:read')")
    @Transactional(readOnly = true)
    public TimeCard get(UUID id) {
        return find(id);
    }

    /** @throws BusinessException {@code TIME_CLOCK_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('hr.time-card:create')")
    @Transactional
    public TimeCard create(String cardNo, UUID employeeId, LocalDate from, @Nullable LocalDate to) {
        locks.lock(TOPIC);
        List<FieldViolation> violations = violations(cardNo, employeeId, new DatePeriod(from, to), null);
        String number = normalized(cardNo);
        if (!violations.isEmpty() || number == null) {
            throw invalid(violations);
        }
        requireScope(CREATE, employeeId);
        return saved(new TimeCard(number, employeeId, from, to));
    }

    @PreAuthorize("hasAuthority('hr.time-card:update')")
    @Transactional
    public TimeCard update(UUID id, long expectedVersion, LocalDate from, @Nullable LocalDate to) {
        locks.lock(TOPIC);
        TimeCard card = find(id);
        requireScope(UPDATE, card.getEmployeeId());
        ETags.requireVersion(card, expectedVersion);
        List<FieldViolation> violations =
                violations(card.getCardNo(), card.getEmployeeId(), new DatePeriod(from, to), id);
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        card.change(from, to);
        return saved(card);
    }

    /** Xóa dòng gán nhầm; người thôi dùng thẻ thì ghi ngày cuối. */
    @PreAuthorize("hasAuthority('hr.time-card:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        locks.lock(TOPIC);
        TimeCard card = find(id);
        requireScope(UPDATE, card.getEmployeeId());
        ETags.requireVersion(card, expectedVersion);
        cards.delete(card);
        cards.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Lỗi của một dòng thẻ; {@code self} là dòng đang sửa, trống khi thêm mới. */
    List<FieldViolation> violations(String cardNo, UUID employeeId, DatePeriod period, @Nullable UUID self) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!staff.of(List.of(employeeId)).containsKey(employeeId)) {
            violations.add(new FieldViolation("employeeId", "Không có nhân viên này."));
        }
        if (!period.ordered()) {
            violations.add(new FieldViolation("validTo", "Ngày cuối không trước ngày đầu."));
        }
        String number = normalized(cardNo);
        if (number == null) {
            violations.add(
                    new FieldViolation("cardNo", "Gồm 1–50 chữ không dấu, số, dấu chấm, gạch ngang, gạch dưới."));
        } else if (cards.findByCardNo(number).stream()
                .anyMatch(other -> !other.requireId().equals(self)
                        && period.overlaps(new DatePeriod(other.getValidFrom(), other.getValidTo())))) {
            violations.add(new FieldViolation(
                    "cardNo", "Thẻ này đã gán cho một nhân viên trong khoảng ngày đó; đóng dòng cũ trước."));
        }
        return violations;
    }

    private void requireScope(String permission, UUID employeeId) {
        Staff employee = staff.of(List.of(employeeId)).get(employeeId);
        if (employee != null) {
            masterData.requireWriteScope(permission, employee.orgUnitId(), "thẻ chấm công của đơn vị này");
        }
    }

    private TimeCard saved(TimeCard card) {
        TimeCard saved = cards.saveAndFlush(card);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private TimeCard find(UUID id) {
        return cards.findById(id)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy dòng gán thẻ " + id));
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(HrErrorCode.TIME_CLOCK_INVALID, "Dòng gán thẻ không hợp lệ.", violations);
    }
}
