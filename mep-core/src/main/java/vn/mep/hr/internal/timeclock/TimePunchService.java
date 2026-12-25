package vn.mep.hr.internal.timeclock;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.PostedTimesheets;
import vn.mep.hr.internal.PostedTimesheets.PostedDay;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Lượt quẹt thẻ (ADR 0062): xem {@code hr.time-punch:read}, nạp tệp và bổ sung {@code :create}, loại {@code :cancel}. Lượt quẹt không sửa,
 * không xóa. Bổ sung và loại đi qua khóa dòng nhân viên như duyệt bảng công, và bị từ chối khi ngày công đó đã nằm trên bảng công đã
 * duyệt. Lượt đến từ máy hay từ tệp thì luôn nhận, kể cả khi bảng công đã duyệt: đó là dữ liệu gốc.
 */
@Service
public class TimePunchService {

    static final String TOPIC = "hr.time_punch";

    /** Khoảng ngày xa nhất của một lần xem. */
    static final int MAX_DAYS = 62;

    private static final String CREATE = "hr.time-punch:create";
    private static final String CANCEL = "hr.time-punch:cancel";

    private final PunchLedger ledger;
    private final TimeCardRepository cards;
    private final ShiftPlans plans;
    private final StaffDirectory staff;
    private final PostedTimesheets posted;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;

    TimePunchService(
            PunchLedger ledger,
            TimeCardRepository cards,
            ShiftPlans plans,
            StaffDirectory staff,
            PostedTimesheets posted,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.ledger = ledger;
        this.cards = cards;
        this.plans = plans;
        this.staff = staff;
        this.posted = posted;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
    }

    /** Lượt quẹt của các ngày theo lịch trong {@code [from, to]}, kể cả lượt đã loại. */
    @PreAuthorize("hasAuthority('hr.time-punch:read')")
    @Transactional(readOnly = true)
    public CursorPage<TimePunch> page(
            LocalDate from, LocalDate to, @Nullable UUID employeeId, boolean unmatched, CursorQuery cursor) {
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation(
                            "to", "Không trước ngày đầu, mỗi lần xem tối đa " + MAX_DAYS + " ngày.")));
        }
        List<TimePunch> rows =
                ledger.page(startOf(from), startOf(to.plusDays(1)), employeeId, unmatched, cursor, zone());
        return CursorPage.of(rows, cursor.size(), TimePunch::id);
    }

    /**
     * Bổ sung một lượt cho người quên quẹt.
     *
     * @throws BusinessException {@code TIME_CLOCK_INVALID}, {@code TIME_PUNCH_CLOSED}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('hr.time-punch:create')")
    @Transactional
    public TimePunch add(UUID employeeId, Instant punchedAt, String reason) {
        Instant at = punchedAt.truncatedTo(ChronoUnit.SECONDS);
        Staff employee = staff.lock(employeeId)
                .orElseThrow(() -> invalid(new FieldViolation("employeeId", "Không có nhân viên này.")));
        masterData.requireWriteScope(CREATE, employee.orgUnitId(), "lượt quẹt của đơn vị này");
        String problem = PunchTimes.problem(at, clock.instant());
        if (problem != null) {
            throw invalid(new FieldViolation("punchedAt", problem));
        }
        LocalDate workDate = workDateOf(employeeId, at);
        if (cards.ofEmployees(List.of(employeeId), workDate, workDate).isEmpty()) {
            throw invalid(new FieldViolation(
                    "employeeId", "Nhân viên không có thẻ chấm công hiệu lực ngày " + workDate + "; gán thẻ trước."));
        }
        requireOpen(employeeId, workDate);
        UUID id = ledger.addManual(employeeId, at, reason, CurrentUser.require().userId(), clock.instant());
        platform.notifyChange(TOPIC, id);
        return find(id);
    }

    /**
     * Loại một lượt sai, ví dụ đồng hồ của máy chạy sai. Không có đường khôi phục: cần thì bổ sung lượt mới.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT} khi đã loại, {@code TIME_PUNCH_CLOSED}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('hr.time-punch:cancel')")
    @Transactional
    public TimePunch markVoided(UUID id, String reason) {
        TimePunch punch = find(id);
        for (Staff employee : staff.lock(ownersOf(punch)).values()) {
            masterData.requireWriteScope(CANCEL, employee.orgUnitId(), "lượt quẹt của đơn vị này");
            requireOpen(employee.id(), workDateOf(employee.id(), punch.punchedAt()));
        }
        if (!ledger.markVoided(id, reason, CurrentUser.require().userId(), clock.instant())) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Lượt quẹt này đã bị loại trước đó.");
        }
        platform.notifyChange(TOPIC, id);
        return find(id);
    }

    /** Ghi lượt của một tệp nhập; quyền do {@link TimePunchImportTarget} kiểm. */
    void addFile(Collection<PunchLedger.FilePunch> punches) {
        UUID user = CurrentUser.require().userId();
        ledger.addAll(punches, user, clock.instant());
        platform.notifyChange(TOPIC, user);
    }

    /** Người mà lượt này có thể tính công cho: người giữ thẻ ở ngày quẹt hoặc ngày kề (ca đêm quẹt ra vào sáng hôm sau). */
    private Collection<UUID> ownersOf(TimePunch punch) {
        if (punch.cardNo() == null) {
            return punch.employeeId() == null ? List.of() : List.of(punch.employeeId());
        }
        LocalDate day = local(punch.punchedAt()).toLocalDate();
        List<UUID> owners = new ArrayList<>();
        for (UUID holder : ledger.holders(punch.cardNo(), day.minusDays(1), day.plusDays(1))) {
            LocalDate workDate = workDateOf(holder, punch.punchedAt());
            if (!cards.ofEmployees(List.of(holder), workDate, workDate).isEmpty()) {
                owners.add(holder);
            }
        }
        return owners;
    }

    private void requireOpen(UUID employeeId, LocalDate workDate) {
        List<PostedDay> days = posted.days(List.of(employeeId), workDate, workDate);
        if (!days.isEmpty()) {
            throw new BusinessException(
                    HrErrorCode.TIME_PUNCH_CLOSED,
                    "Ngày công " + workDate + " đã nằm trên bảng công "
                            + days.getFirst().docNo() + " đã duyệt; đảo bảng công trước.");
        }
    }

    private LocalDate workDateOf(UUID employeeId, Instant at) {
        LocalDateTime time = local(at);
        LocalDate day = time.toLocalDate();
        return plans.of(List.of(employeeId), day.minusDays(1), day.plusDays(1)).workDateOf(employeeId, time);
    }

    private LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone());
    }

    private Instant startOf(LocalDate date) {
        return date.atStartOfDay(clock.getZone()).toInstant();
    }

    private String zone() {
        return clock.getZone().getId();
    }

    private TimePunch find(UUID id) {
        return ledger.find(id, zone())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lượt quẹt " + id));
    }

    private static BusinessException invalid(FieldViolation violation) {
        return new BusinessException(HrErrorCode.TIME_CLOCK_INVALID, "Lượt quẹt không hợp lệ.", List.of(violation));
    }
}
