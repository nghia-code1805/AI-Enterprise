package vn.mep.hr.internal.timeclock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.ShiftTimes;
import vn.mep.hr.internal.calendar.WorkCalendar;

/** Công suy ra từ lượt quẹt, cho bảng công. Không kiểm quyền: người gọi đã kiểm quyền của mình. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PunchDays {

    private final PunchLedger ledger;
    private final TimeCardRepository cards;
    private final ShiftPlans plans;
    private final PunchSettingRepository settings;
    private final Clock clock;

    PunchDays(
            PunchLedger ledger,
            TimeCardRepository cards,
            ShiftPlans plans,
            PunchSettingRepository settings,
            Clock clock) {
        this.ledger = ledger;
        this.cards = cards;
        this.plans = plans;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * Mọi ngày đã qua của tháng mà người đó đang làm việc và có thẻ hiệu lực, kể cả ngày không có lượt nào. Người không có thẻ thì không có
     * mặt trong kết quả.
     *
     * @param leaveDays phần ngày nghỉ theo đơn đã duyệt của một người trong một ngày; 0 khi không nghỉ
     */
    public List<PunchedDay> of(
            Collection<Staff> people,
            YearMonth month,
            WorkCalendar calendar,
            BiFunction<UUID, LocalDate, BigDecimal> leaveDays) {
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        Set<UUID> ids = people.stream().map(Staff::id).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<TimeCard>> cardsOf =
                cards.ofEmployees(ids, from, to).stream().collect(Collectors.groupingBy(TimeCard::getEmployeeId));
        ShiftPlan plan = plans.of(cardsOf.keySet(), from, to);
        PunchSetting.Content setting =
                settings.findCurrent().map(PunchSetting::content).orElse(PunchSetting.Content.DEFAULT);
        Map<UUID, List<TimePunch>> manual = new HashMap<>();
        Map<String, List<TimePunch>> byCard = new HashMap<>();
        // Ca đêm cuối tháng quẹt ra ở tháng sau, và ranh giới ngày đầu có thể rơi vào tháng trước.
        for (TimePunch punch : ledger.effective(
                cardsOf.keySet(),
                cardsOf.values().stream()
                        .flatMap(List::stream)
                        .map(TimeCard::getCardNo)
                        .collect(Collectors.toSet()),
                startOf(from.minusDays(1)),
                startOf(to.plusDays(3)))) {
            if (punch.cardNo() != null) {
                byCard.computeIfAbsent(punch.cardNo(), key -> new ArrayList<>()).add(punch);
            } else if (punch.employeeId() != null) {
                manual.computeIfAbsent(punch.employeeId(), key -> new ArrayList<>())
                        .add(punch);
            }
        }

        LocalDateTime now = local(clock.instant());
        List<PunchedDay> days = new ArrayList<>();
        for (Staff employee : people) {
            List<TimeCard> own = cardsOf.getOrDefault(employee.id(), List.of());
            for (LocalDate date : own.isEmpty()
                    ? List.<LocalDate>of()
                    : from.datesUntil(to.plusDays(1)).toList()) {
                List<TimeCard> valid =
                        own.stream().filter(card -> card.covers(date)).toList();
                ShiftPlan.Window window = plan.dayOf(employee.id(), date);
                if (valid.isEmpty() || !employee.employedOn(date) || window.to().isAfter(now)) {
                    continue;
                }
                List<TimePunch> punches = new ArrayList<>(manual.getOrDefault(employee.id(), List.of()));
                valid.forEach(card -> punches.addAll(byCard.getOrDefault(card.getCardNo(), List.of())));
                punches.removeIf(punch -> !window.contains(local(punch.punchedAt())));
                punches.sort(Comparator.comparing(TimePunch::punchedAt));
                days.add(day(
                        employee.id(),
                        date,
                        plan.shiftOn(employee.id(), date),
                        punches,
                        calendar,
                        leaveDays.apply(employee.id(), date),
                        setting));
            }
        }
        return days;
    }

    /** Người này đã bổ sung hoặc loại lượt quẹt nào của các nhân viên trong tháng: họ đã sửa số liệu của bảng công. */
    public boolean editedBy(UUID user, Set<UUID> employeeIds, YearMonth month) {
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        return ledger.touchedBy(user, startOf(from.minusDays(1)), startOf(to.plusDays(3))).stream()
                .flatMap(punch -> workDatesOf(punch).entrySet().stream())
                .anyMatch(entry -> employeeIds.contains(entry.getKey())
                        && YearMonth.from(entry.getValue()).equals(month));
    }

    /**
     * Người mà lượt này có thể tính công cho, kèm ngày công: người giữ thẻ ở ngày quẹt hoặc ngày kề, vì ca đêm quẹt ra vào sáng hôm sau.
     */
    Map<UUID, LocalDate> workDatesOf(TimePunch punch) {
        Map<UUID, LocalDate> owners = new HashMap<>();
        if (punch.cardNo() == null) {
            if (punch.employeeId() != null) {
                owners.put(punch.employeeId(), workDateOf(punch.employeeId(), punch.punchedAt()));
            }
            return owners;
        }
        LocalDate day = local(punch.punchedAt()).toLocalDate();
        for (UUID holder : ledger.holders(punch.cardNo(), day.minusDays(1), day.plusDays(1))) {
            LocalDate workDate = workDateOf(holder, punch.punchedAt());
            if (cards.ofEmployees(List.of(holder), workDate, workDate).stream()
                    .anyMatch(card -> card.getCardNo().equals(punch.cardNo()))) {
                owners.put(holder, workDate);
            }
        }
        return owners;
    }

    LocalDate workDateOf(UUID employeeId, Instant at) {
        LocalDateTime time = local(at);
        LocalDate day = time.toLocalDate();
        return plans.of(List.of(employeeId), day.minusDays(1), day.plusDays(1)).workDateOf(employeeId, time);
    }

    private PunchedDay day(
            UUID employeeId,
            LocalDate date,
            @Nullable ShiftTimes shift,
            List<TimePunch> punches,
            WorkCalendar calendar,
            BigDecimal leaveDays,
            PunchSetting.Content setting) {
        PunchCalculator.Result result = PunchCalculator.calculate(
                new PunchCalculator.Day(
                        date,
                        shift,
                        calendar.typeOf(date) != DayType.NORMAL,
                        leaveDays,
                        calendar.hoursPerDay(),
                        punches.stream().map(punch -> local(punch.punchedAt())).toList()),
                setting);
        return new PunchedDay(
                employeeId,
                date,
                shift == null ? null : shift.id(),
                punches.isEmpty() ? null : punches.getFirst().punchedAt(),
                punches.isEmpty() ? null : punches.getLast().punchedAt(),
                (int) punches.stream()
                        .filter(punch -> punch.source() == TimePunch.Source.MANUAL)
                        .count(),
                result.workHours(),
                result.nightHours(),
                result.extraDayHours(),
                result.extraNightHours(),
                result.findings());
    }

    private LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone());
    }

    private Instant startOf(LocalDate date) {
        return date.atStartOfDay(clock.getZone()).toInstant();
    }
}
