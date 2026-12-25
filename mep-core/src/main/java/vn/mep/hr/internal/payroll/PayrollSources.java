package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.hr.PieceworkSource;
import vn.mep.hr.PieceworkSource.PieceworkTotal;
import vn.mep.hr.internal.PayrollPayments;
import vn.mep.hr.internal.PayrollPayments.DueAdvance;
import vn.mep.hr.internal.PostedTimesheets;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.PayrollSetting;
import vn.mep.hr.internal.calendar.StandardDaysMode;
import vn.mep.hr.internal.calendar.WageRegionCode;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.hr.internal.contract.ContractComponent;
import vn.mep.hr.internal.contract.ContractTimeline;
import vn.mep.hr.internal.contract.ContractTimeline.Segment;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.hr.internal.paycomponent.PayComponents;
import vn.mep.hr.internal.paycomponent.PayRule;
import vn.mep.hr.internal.payroll.PayrollInputs.Day;
import vn.mep.hr.internal.payroll.PayrollInputs.Person;
import vn.mep.hr.internal.payroll.PayrollInputs.Piecework;
import vn.mep.hr.internal.payroll.PayrollInputs.Setup;
import vn.mep.hr.internal.payroll.PayrollInputs.Terms;
import vn.mep.hr.internal.payroll.PayslipResult.Issue;
import vn.mep.hr.internal.payroll.PayslipResult.Severity;
import vn.mep.hr.internal.personnel.CostGroup;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;

/**
 * Đọc mọi đầu vào của một bảng lương: tham số, lịch, khoản lương, hợp đồng, bảng công, tiền khoán, người phụ thuộc, tạm ứng đã chi, số nhập tay. Lúc tính, lúc trình và
 * mỗi lần duyệt đều đọc qua đây nên {@link Source#hash()} khác nhau nghĩa là số liệu nguồn đã đổi (ADR 0058).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PayrollSources {

    private final PayrollParamsReader params;
    private final WorkCalendars calendars;
    private final PayComponents components;
    private final ContractTimeline contracts;
    private final PostedTimesheets timesheets;
    private final PieceworkSource piecework;
    private final PayrollPayments payments;
    private final MasterDataApi masterData;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    PayrollSources(
            PayrollParamsReader params,
            WorkCalendars calendars,
            PayComponents components,
            ContractTimeline contracts,
            PostedTimesheets timesheets,
            PieceworkSource piecework,
            PayrollPayments payments,
            MasterDataApi masterData,
            JdbcClient jdbc,
            JsonMapper json) {
        this.params = params;
        this.calendars = calendars;
        this.components = components;
        this.contracts = contracts;
        this.timesheets = timesheets;
        this.piecework = piecework;
        this.payments = payments;
        this.masterData = masterData;
        this.jdbc = jdbc;
        this.json = json.rebuild()
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .build();
    }

    /**
     * Một người của bảng lương.
     *
     * @param contractIds các bản hợp đồng đã dùng
     * @param advanceLineIds dòng tạm ứng trừ vào tháng này
     * @param issues      vấn đề thấy ngay khi đọc nguồn, ngoài những gì phép tính tự thấy
     * @param snapshot    JSON của mọi thứ ở trên
     */
    record Member(
            UUID employeeId,
            UUID orgUnitId,
            @Nullable CostGroup costGroup,
            Person person,
            List<UUID> contractIds,
            List<UUID> advanceLineIds,
            List<Issue> issues,
            String snapshot) {}

    /** @param setupSnapshot JSON của phần chung */
    record Source(Setup setup, String setupSnapshot, List<Member> members, String hash) {}

    private record Staff(
            UUID id,
            UUID orgUnitId,
            @Nullable CostGroup costGroup,
            @Nullable LocalDate hireDate) {}

    /** Phần chung; ném {@code LEGAL_PARAM_NOT_FOUND} khi thiếu tham số, nên gọi thử được lúc người dùng yêu cầu tính. */
    Setup setup(YearMonth month, LocalDate payDate) {
        LocalDate monthEnd = month.atEndOfMonth();
        PayrollSetting.Content setting = calendars.setting();
        List<PayRule> rules = components.effective(monthEnd);
        Set<String> exemptParams = new TreeSet<>();
        for (PayRule rule : rules) {
            String param = rule.exemptParam();
            if (param != null) {
                exemptParams.add(param);
            }
        }
        BigDecimal calendarDays =
                BigDecimal.valueOf(calendars.between(month.atDay(1), monthEnd).calendarDays(month));
        BigDecimal fixed = setting.fixedStandardDays();
        return new Setup(
                month,
                setting.standardDaysMode() == StandardDaysMode.FIXED && fixed != null ? fixed : calendarDays,
                calendarDays,
                setting.hoursPerDay(),
                rules,
                params.read(monthEnd, payDate, setting, exemptParams));
    }

    Source read(Payroll payroll) {
        YearMonth month = payroll.getMonth();
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        UUID legalEntity = payroll.getOrgUnitId();
        Setup setup = setup(month, payroll.getPayDate());

        Map<UUID, List<Segment>> segments = contracts.inMonth(month);
        Map<UUID, List<PieceworkTotal>> pieces =
                piecework.piecework(month).stream().collect(Collectors.groupingBy(PieceworkTotal::employeeId));
        Map<UUID, Map<String, BigDecimal>> monthly = new HashMap<>();
        payroll.inputs()
                .forEach(input -> monthly.computeIfAbsent(input.employeeId(), id -> new TreeMap<>())
                        .put(input.componentCode(), input.amount()));
        Map<UUID, PayrollOverride.Content> overrides = payroll.overrides().stream()
                .collect(Collectors.toMap(PayrollOverride.Content::employeeId, override -> override));

        Set<UUID> candidates = new TreeSet<>(segments.keySet());
        candidates.addAll(pieces.keySet());
        candidates.addAll(monthly.keySet());
        candidates.addAll(overrides.keySet());
        Map<UUID, Optional<UUID>> entityOfUnit = new HashMap<>();
        List<Staff> people = staff(candidates).stream()
                .filter(person -> belongs(person, segments.get(person.id()), legalEntity, entityOfUnit))
                .toList();
        List<UUID> ids = people.stream().map(Staff::id).toList();
        Map<UUID, List<Day>> days = days(ids, from, to);
        Map<UUID, BigDecimal> overtimeBefore = new HashMap<>(timesheets.openingOvertime(ids, month.getYear()));
        if (from.getDayOfYear() > 1) {
            timesheets
                    .days(ids, from.withDayOfYear(1), from.minusDays(1))
                    .forEach(day -> overtimeBefore.merge(day.employeeId(), day.overtimeHours(), BigDecimal::add));
        }
        Map<UUID, Integer> dependents =
                dependents(ids, YearMonth.from(payroll.getPayDate()).atDay(1));
        Map<UUID, String> codes = componentCodes();
        Map<UUID, Optional<WageRegionCode>> regions = new HashMap<>();
        WorkCalendar calendar = calendars.between(from, to);
        Map<UUID, List<DueAdvance>> advances = payments.dueAdvances(legalEntity, to, ids);

        List<Member> members = new ArrayList<>();
        for (Staff person : people) {
            List<Segment> own = segments.getOrDefault(person.id(), List.of());
            List<PieceworkTotal> ownPieces = pieces.getOrDefault(person.id(), List.of());
            PayrollOverride.Content override = overrides.get(person.id());
            List<DueAdvance> ownAdvances = override != null && override.deferAdvance()
                    ? List.of()
                    : advances.getOrDefault(person.id(), List.of());
            Person input = new Person(
                    person.hireDate(),
                    regions.computeIfAbsent(person.orgUnitId(), unit -> calendars.regionOf(unit, to))
                            .orElse(null),
                    own.stream().map(segment -> terms(segment, codes)).toList(),
                    days.getOrDefault(person.id(), List.of()),
                    ownPieces.stream()
                            .map(piece -> new Piecework(piece.orgUnitId(), piece.productionOrderId(), piece.amount()))
                            .toList(),
                    monthly.getOrDefault(person.id(), Map.of()),
                    dependents.getOrDefault(person.id(), 0),
                    overtimeBefore.getOrDefault(person.id(), BigDecimal.ZERO),
                    override == null ? null : override.contribute(),
                    ownAdvances.stream().map(DueAdvance::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
            List<UUID> contractIds = own.stream().map(Segment::contractId).toList();
            List<Issue> issues = issues(person.costGroup(), input, reportedHours(ownPieces), calendar);
            Map<String, @Nullable Object> snapshot = new LinkedHashMap<>();
            snapshot.put("employeeId", person.id());
            snapshot.put("orgUnitId", person.orgUnitId());
            snapshot.put("costGroup", person.costGroup());
            snapshot.put("contractIds", contractIds);
            snapshot.put("input", input);
            snapshot.put("reportedHours", reportedHours(ownPieces));
            members.add(new Member(
                    person.id(),
                    person.orgUnitId(),
                    person.costGroup(),
                    input,
                    contractIds,
                    ownAdvances.stream().map(DueAdvance::lineId).toList(),
                    issues,
                    json.writeValueAsString(snapshot)));
        }
        String setupSnapshot = json.writeValueAsString(describe(setup, payroll.getPayDate()));
        return new Source(setup, setupSnapshot, members, hash(setupSnapshot, members));
    }

    /** Người có hợp đồng thì theo pháp nhân ký; người không có hợp đồng trong tháng thì theo pháp nhân của đơn vị. */
    private boolean belongs(
            Staff person, @Nullable List<Segment> segments, UUID legalEntity, Map<UUID, Optional<UUID>> entityOfUnit) {
        if (segments != null) {
            return segments.stream().anyMatch(segment -> segment.orgUnitId().equals(legalEntity));
        }
        return entityOfUnit
                .computeIfAbsent(
                        person.orgUnitId(),
                        unit -> masterData.legalEntityOf(unit).map(LegalEntityInfo::orgUnitId))
                .filter(legalEntity::equals)
                .isPresent();
    }

    private static Terms terms(Segment segment, Map<UUID, String> codes) {
        Map<String, BigDecimal> allowances = new TreeMap<>();
        for (ContractComponent.Allowance allowance : segment.allowances()) {
            allowances.put(
                    codes.getOrDefault(
                            allowance.componentId(), allowance.componentId().toString()),
                    allowance.amount());
        }
        return new Terms(
                segment.from(),
                segment.to(),
                segment.terms().wageType(),
                segment.terms().wage(),
                segment.terms().taxMethod(),
                segment.terms().socialInsurance(),
                segment.terms().healthInsurance(),
                segment.terms().unemploymentInsurance(),
                allowances);
    }

    /** @param reported giờ công của người đó ở phiếu báo công đoạn trong tháng */
    static List<Issue> issues(@Nullable CostGroup costGroup, Person input, BigDecimal reported, WorkCalendar calendar) {
        List<Issue> issues = new ArrayList<>();
        if (costGroup == null) {
            issues.add(new Issue(Severity.ERROR, "Chưa chọn nhóm chi phí tiền lương trên hồ sơ nhân viên."));
        }
        Set<LocalDate> covered = input.days().stream().map(Day::date).collect(Collectors.toSet());
        long missing = input.terms().stream()
                .flatMap(terms -> terms.from().datesUntil(terms.to().plusDays(1)))
                .filter(date -> !calendar.isRestDay(date) && !covered.contains(date))
                .count();
        if (missing > 0 && !covered.isEmpty()) {
            issues.add(new Issue(
                    Severity.WARNING, "Bảng công thiếu " + missing + " ngày làm việc: tính là không hưởng lương."));
        }
        BigDecimal worked = input.days().stream()
                .map(day -> day.workHours().add(day.overtimeDayHours()).add(day.overtimeNightHours()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (reported.compareTo(worked) > 0) {
            issues.add(new Issue(
                    Severity.WARNING,
                    "Giờ công ở phiếu báo công đoạn (" + plain(reported) + ") nhiều hơn giờ trên bảng công ("
                            + plain(worked) + ")."));
        }
        return issues;
    }

    private static BigDecimal reportedHours(List<PieceworkTotal> pieces) {
        return pieces.stream().map(PieceworkTotal::laborHours).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /** Phần chung ở dạng đọc lại được: công thức là chữ, không phải cây đã đọc. */
    private static Map<String, @Nullable Object> describe(Setup setup, LocalDate payDate) {
        List<Map<String, @Nullable Object>> rules = new ArrayList<>();
        for (PayRule rule : setup.rules()) {
            Map<String, @Nullable Object> entry = new LinkedHashMap<>();
            entry.put("code", rule.code());
            entry.put("name", rule.name());
            entry.put("kind", rule.kind());
            entry.put("appliesTo", rule.appliesTo());
            entry.put("formula", rule.formula().source());
            entry.put("taxTreatment", rule.taxTreatment());
            entry.put("exemptParam", rule.exemptParam());
            entry.put("exemptAmount", rule.exemptAmount());
            entry.put("insurable", rule.insurable());
            entry.put("overtimeBase", rule.overtimeBase());
            entry.put("accountCode", rule.accountCode());
            rules.add(entry);
        }
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("month", setup.month().toString());
        content.put("payDate", payDate);
        content.put("standardDays", setup.standardDays());
        content.put("calendarDays", setup.calendarDays());
        content.put("hoursPerDay", setup.hoursPerDay());
        content.put("params", setup.params());
        content.put("rules", rules);
        return content;
    }

    private static String hash(String setupSnapshot, List<Member> members) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(setupSnapshot.getBytes(StandardCharsets.UTF_8));
            for (Member member : members) {
                digest.update(member.snapshot().getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM không có SHA-256", e);
        }
    }

    private List<Staff> staff(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select id, org_unit_id, cost_group, hire_date from hr.employee where id in (:ids) order by id")
                .param("ids", ids)
                .query((rs, n) -> {
                    String group = rs.getString("cost_group");
                    return new Staff(
                            rs.getObject("id", UUID.class),
                            rs.getObject("org_unit_id", UUID.class),
                            group == null ? null : CostGroup.valueOf(group),
                            rs.getObject("hire_date", LocalDate.class));
                })
                .list();
    }

    private Map<UUID, List<Day>> days(List<UUID> ids, LocalDate from, LocalDate to) {
        Map<UUID, List<Day>> days = new HashMap<>();
        for (PostedTimesheets.WorkedDay day : timesheets.workedDays(ids, from, to)) {
            String leaveType = day.leaveType();
            days.computeIfAbsent(day.employeeId(), id -> new ArrayList<>())
                    .add(new Day(
                            day.workDate(),
                            DayType.valueOf(day.dayType()),
                            day.workHours(),
                            day.nightHours(),
                            day.overtimeDayHours(),
                            day.overtimeNightHours(),
                            leaveType == null ? null : LeaveType.valueOf(leaveType),
                            day.leaveDays()));
        }
        return days;
    }

    /** Số người phụ thuộc được giảm trừ trong tháng trả lương. */
    private Map<UUID, Integer> dependents(List<UUID> ids, LocalDate payMonth) {
        Map<UUID, Integer> counts = new HashMap<>();
        if (!ids.isEmpty()) {
            jdbc.sql("""
                            select employee_id, count(*) as dependents from hr.dependent
                            where employee_id in (:ids) and from_month <= :month and (to_month is null or to_month >= :month)
                            group by employee_id
                            """).param("ids", ids).param("month", payMonth).query(rs -> {
                counts.put(rs.getObject("employee_id", UUID.class), rs.getInt("dependents"));
            });
        }
        return counts;
    }

    private Map<UUID, String> componentCodes() {
        Map<UUID, String> codes = new HashMap<>();
        jdbc.sql("select id, code from hr.pay_component").query(rs -> {
            codes.put(rs.getObject("id", UUID.class), rs.getString("code"));
        });
        return codes;
    }
}
