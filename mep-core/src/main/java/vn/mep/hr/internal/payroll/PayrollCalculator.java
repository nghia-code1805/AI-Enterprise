package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.contract.WageType;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.hr.internal.paycomponent.FormulaException;
import vn.mep.hr.internal.paycomponent.PayAppliesTo;
import vn.mep.hr.internal.paycomponent.PayComponentKind;
import vn.mep.hr.internal.paycomponent.PayRule;
import vn.mep.hr.internal.paycomponent.PayVariable;
import vn.mep.hr.internal.paycomponent.SystemPayComponent;
import vn.mep.hr.internal.paycomponent.TaxTreatment;
import vn.mep.hr.internal.payroll.PayrollInputs.Day;
import vn.mep.hr.internal.payroll.PayrollInputs.Person;
import vn.mep.hr.internal.payroll.PayrollInputs.Piecework;
import vn.mep.hr.internal.payroll.PayrollInputs.Setup;
import vn.mep.hr.internal.payroll.PayrollInputs.Terms;
import vn.mep.hr.internal.payroll.PayslipResult.Issue;
import vn.mep.hr.internal.payroll.PayslipResult.Line;
import vn.mep.hr.internal.payroll.PayslipResult.Severity;
import vn.mep.platform.kernel.Amounts;

/**
 * Tính lương một người trong một tháng theo tám bước ở mục 6 của bản thiết kế GĐ 4; thuần Java, không đọc database. Mỗi khoản làm tròn về đồng một
 * lần ở cuối phép tính của nó. Thông điệp của vấn đề không nêu số tiền vì người xem bảng lương có thể không có quyền xem lương từng người. Dữ liệu thiếu hoặc sai thành vấn đề của người đó, không ném lỗi: một người hỏng không làm hỏng cả bảng.
 */
final class PayrollCalculator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Số chữ số lẻ của thương ở bước giữa. */
    private static final int SCALE = 20;

    /** Trần một khoản, theo cột tiền {@code numeric(19,0)}. */
    private static final BigDecimal MAX_AMOUNT = BigDecimal.TEN.pow(18);

    private final Setup setup;
    private final Person person;
    private final List<Line> lines = new ArrayList<>();
    private final List<Issue> issues = new ArrayList<>();
    private final Map<String, BigDecimal> values = new HashMap<>();

    private PayrollCalculator(Setup setup, Person person) {
        this.setup = setup;
        this.person = person;
    }

    static PayslipResult calculate(Setup setup, Person person) {
        return new PayrollCalculator(setup, person).run();
    }

    private PayslipResult run() {
        checkInputs();
        PayslipResult.Days days = days();
        timeWage();
        BigDecimal pieces = piecework();
        overtime(pieces, days);
        checkMinimumWage(days);
        adjustment();
        Contribution contribution = contribution(days);
        variables(days);
        components();
        insurance(contribution);
        return new PayslipResult(totals(contribution), days, List.copyOf(lines), List.copyOf(issues));
    }

    // Bước 1: công

    private void checkInputs() {
        if (person.terms().isEmpty()) {
            error("Không có hợp đồng hiệu lực trong tháng.");
        }
        if (person.days().isEmpty()) {
            error("Chưa có bảng công đã duyệt của tháng.");
        }
        if (person.days().stream().anyMatch(day -> termsOn(day.date()) == null)) {
            error("Bảng công có ngày không nằm trong hợp đồng nào.");
        }
        if (person.terms().stream().map(Terms::taxMethod).distinct().count() > 1) {
            warning("Cách tính thuế đổi giữa tháng: áp cách của hợp đồng cuối tháng cho cả tháng.");
        }
        if (person.terms().stream().map(Terms::allowances).distinct().count() > 1) {
            warning("Phụ cấp trên hợp đồng đổi giữa tháng: tính theo mức cuối tháng.");
        }
    }

    private PayslipResult.Days days() {
        BigDecimal worked = Amounts.divide(sum(person.days(), Day::workHours), setup.hoursPerDay(), SCALE);
        BigDecimal paid = worked.add(paidLeave(day -> true));
        BigDecimal nightHours = sum(person.days(), day -> day.nightHours().add(day.overtimeNightHours()));
        return new PayslipResult.Days(
                Amounts.quantity(worked),
                Amounts.quantity(paid),
                Amounts.quantity(setup.calendarDays().subtract(paid).max(BigDecimal.ZERO)),
                sum(person.days(), PayrollCalculator::overtimeHours),
                nightHours);
    }

    private BigDecimal paidLeave(Predicate<Day> filter) {
        return sum(
                person.days().stream()
                        .filter(filter.and(PayrollCalculator::paidLeaveDay))
                        .toList(),
                Day::leaveDays);
    }

    private static boolean paidLeaveDay(Day day) {
        LeaveType type = day.leaveType();
        return type == LeaveType.ANNUAL || type == LeaveType.PERSONAL || type == LeaveType.HOLIDAY;
    }

    private static BigDecimal overtimeHours(Day day) {
        return day.overtimeDayHours().add(day.overtimeNightHours());
    }

    private @Nullable Terms termsOn(LocalDate date) {
        return person.terms().stream()
                .filter(terms -> terms.covers(date))
                .findFirst()
                .orElse(null);
    }

    // Bước 2: lương thời gian, mỗi đoạn hợp đồng một dòng

    private void timeWage() {
        BigDecimal standardHours = setup.standardDays().multiply(setup.hoursPerDay());
        for (Terms terms : person.terms()) {
            BigDecimal hours = paidLeave(day -> terms.covers(day.date())).multiply(setup.hoursPerDay());
            if (terms.wageType() != WageType.PIECEWORK) {
                hours = hours.add(sum(daysOf(terms), Day::workHours));
            }
            system(
                    SystemPayComponent.TIME_WAGE,
                    Amounts.divide(terms.wage().multiply(hours), standardHours, Amounts.VND_SCALE),
                    BigDecimal.ZERO);
        }
    }

    private List<Day> daysOf(Terms terms) {
        return person.days().stream().filter(day -> terms.covers(day.date())).toList();
    }

    // Bước 3: tiền khoán

    private BigDecimal piecework() {
        if (person.piecework().isEmpty() || person.terms().isEmpty()) {
            return BigDecimal.ZERO;
        }
        if (person.terms().stream().allMatch(terms -> terms.wageType() == WageType.TIME)) {
            warning("Hưởng lương thời gian nhưng có tiền khoán ở phiếu báo công đoạn: không trả phần này.");
            return BigDecimal.ZERO;
        }
        for (Piecework piece : person.piecework()) {
            if (piece.amount().signum() != 0) {
                add(new Line(
                        SystemPayComponent.PIECEWORK.name(),
                        PayComponentKind.EARNING,
                        piece.amount(),
                        BigDecimal.ZERO,
                        null,
                        piece.orgUnitId(),
                        piece.productionOrderId()));
            }
        }
        return sum(person.piecework(), Piecework::amount);
    }

    // Bước 4: làm thêm, làm đêm

    private void overtime(BigDecimal pieces, PayslipResult.Days days) {
        BigDecimal pieceHours = sum(person.days(), day -> day.workHours().add(overtimeHours(day)));
        BigDecimal overtimePay = BigDecimal.ZERO;
        BigDecimal nightPay = BigDecimal.ZERO;
        for (Terms terms : person.terms()) {
            boolean byPiece = terms.wageType() == WageType.PIECEWORK;
            BigDecimal base = byPiece ? pieces : terms.wage().add(contractAmounts(terms, PayRule::overtimeBase));
            BigDecimal hours = byPiece ? pieceHours : setup.standardDays().multiply(setup.hoursPerDay());
            if (hours.signum() == 0) {
                continue;
            }
            // Tiền khoán đã trả phần gốc của giờ làm thêm nên chỉ trả phần vượt 100%.
            BigDecimal alreadyPaid = byPiece ? HUNDRED : BigDecimal.ZERO;
            BigDecimal overtimeWeight = BigDecimal.ZERO;
            BigDecimal nightWeight = BigDecimal.ZERO;
            for (Day day : daysOf(terms)) {
                overtimeWeight = overtimeWeight
                        .add(day.overtimeDayHours()
                                .multiply(dayRate(day.dayType()).subtract(alreadyPaid)))
                        .add(day.overtimeNightHours().multiply(nightRate(day).subtract(alreadyPaid)));
                nightWeight = nightWeight.add(
                        day.nightHours().multiply(setup.params().overtime().nightAllowance()));
            }
            BigDecimal divisor = hours.multiply(HUNDRED);
            overtimePay = overtimePay.add(Amounts.divide(base.multiply(overtimeWeight), divisor, SCALE));
            nightPay = nightPay.add(Amounts.divide(base.multiply(nightWeight), divisor, SCALE));
        }
        BigDecimal amount = Amounts.vnd(overtimePay);
        system(SystemPayComponent.OVERTIME, amount, amount.subtract(overLimitPay(amount, days.overtimeHours())));
        BigDecimal night = Amounts.vnd(nightPay);
        system(SystemPayComponent.NIGHT_ALLOWANCE, night, night);
    }

    private BigDecimal dayRate(DayType dayType) {
        PayrollParams.Overtime rates = setup.params().overtime();
        return switch (dayType) {
            case NORMAL -> rates.weekday();
            case REST -> rates.restDay();
            case HOLIDAY -> rates.holiday();
        };
    }

    /** Tỷ lệ ban ngày cộng phụ cấp đêm, cộng 20% đơn giá ban ngày của ngày đó (ngày thường chưa làm thêm ban ngày thì đơn giá là 100%). */
    private BigDecimal nightRate(Day day) {
        PayrollParams.Overtime rates = setup.params().overtime();
        BigDecimal dayRate = dayRate(day.dayType());
        BigDecimal daytimePrice =
                day.dayType() == DayType.NORMAL && day.overtimeDayHours().signum() == 0 ? HUNDRED : dayRate;
        return dayRate.add(rates.nightAllowance())
                .add(Amounts.divide(rates.nightOvertimeExtra().multiply(daytimePrice), HUNDRED, SCALE));
    }

    /** Phần tiền làm thêm của giờ vượt giới hạn tháng hoặc năm: vẫn trả nhưng chịu thuế, chia theo tỷ lệ giờ. */
    private BigDecimal overLimitPay(BigDecimal amount, BigDecimal hours) {
        PayrollParams.Overtime rates = setup.params().overtime();
        BigDecimal overMonth = hours.subtract(rates.monthLimit());
        BigDecimal overYear = person.overtimeHoursBefore().add(hours).subtract(rates.yearLimit());
        BigDecimal over = overMonth.max(overYear).min(hours);
        if (over.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        warning("Giờ làm thêm vượt giới hạn " + plain(over) + " giờ: phần tiền tương ứng chịu thuế.");
        return Amounts.divide(amount.multiply(over), hours, Amounts.VND_SCALE);
    }

    /** Người hưởng đủ công cả tháng mà lương và tiền khoán chưa tới lương tối thiểu vùng. */
    private void checkMinimumWage(PayslipResult.Days days) {
        BigDecimal minimum = minimumWage();
        BigDecimal pay = value(SystemPayComponent.TIME_WAGE).add(value(SystemPayComponent.PIECEWORK));
        if (minimum != null
                && !person.terms().isEmpty()
                && !person.days().isEmpty()
                && days.unpaid().signum() == 0
                && pay.compareTo(minimum) < 0) {
            warning("Lương của tháng làm đủ công thấp hơn lương tối thiểu vùng " + person.region() + ".");
        }
    }

    private @Nullable BigDecimal minimumWage() {
        return person.region() == null
                ? null
                : setup.params().insurance().minimumWages().get(person.region());
    }

    // Bước 5: khoản khác

    private void adjustment() {
        BigDecimal amount = person.monthlyInputs().get(SystemPayComponent.ADJUSTMENT.name());
        system(SystemPayComponent.ADJUSTMENT, amount == null ? BigDecimal.ZERO : amount, BigDecimal.ZERO);
    }

    private void variables(PayslipResult.Days days) {
        LocalDate hireDate = person.hireDate();
        long seniority = hireDate == null
                ? 0
                : Math.max(
                        0,
                        ChronoUnit.MONTHS.between(
                                hireDate, setup.month().plusMonths(1).atDay(1)));
        put(
                PayVariable.CONTRACT_WAGE,
                person.terms().isEmpty() ? BigDecimal.ZERO : lastTerms().wage());
        put(PayVariable.STANDARD_DAYS, setup.standardDays());
        put(PayVariable.WORKED_DAYS, days.worked());
        put(PayVariable.PAID_DAYS, days.paid());
        put(PayVariable.UNPAID_DAYS, days.unpaid());
        put(PayVariable.OVERTIME_HOURS, days.overtimeHours());
        put(PayVariable.NIGHT_HOURS, days.nightHours());
        put(PayVariable.SENIORITY_MONTHS, BigDecimal.valueOf(seniority));
        put(PayVariable.DEPENDENTS, BigDecimal.valueOf(person.dependents()));
    }

    private void components() {
        if (person.terms().isEmpty()) {
            return;
        }
        Map<String, BigDecimal> onContract = lastTerms().allowances();
        Map<String, BigDecimal> exemptionsLeft =
                new HashMap<>(setup.params().tax().exemptions());
        for (PayRule rule : setup.rules()) {
            BigDecimal given = switch (rule.appliesTo()) {
                case ALL -> BigDecimal.ZERO;
                case CONTRACT -> onContract.get(rule.code());
                case INPUT -> person.monthlyInputs().get(rule.code());
            };
            if (given == null) {
                continue;
            }
            BigDecimal amount = evaluated(rule, given);
            if (amount.signum() != 0) {
                add(new Line(
                        rule.code(),
                        rule.kind(),
                        amount,
                        exempt(rule, amount, exemptionsLeft),
                        rule.accountCode(),
                        null,
                        null));
            }
        }
        checkUnknown(onContract, PayAppliesTo.CONTRACT, "Hợp đồng");
        checkUnknown(person.monthlyInputs(), PayAppliesTo.INPUT, "Số nhập của tháng");
    }

    private BigDecimal evaluated(PayRule rule, BigDecimal given) {
        try {
            BigDecimal raw = rule.formula()
                    .evaluate(name -> PayVariable.AMOUNT.name().equals(name)
                            ? given
                            : values.getOrDefault(name, BigDecimal.ZERO));
            if (raw.abs().compareTo(MAX_AMOUNT) >= 0) {
                throw new FormulaException("Kết quả quá lớn.");
            }
            BigDecimal amount = Amounts.vnd(raw);
            if (amount.signum() < 0) {
                throw new FormulaException("Kết quả âm; truy thu thì nhập vào khoản ADJUSTMENT.");
            }
            return amount;
        } catch (FormulaException e) {
            error("Khoản " + rule.code() + ": " + e.problem());
            return BigDecimal.ZERO;
        }
    }

    /** Hai khoản dùng chung một khóa tham số cũng chung một mức miễn thuế trong tháng. */
    private BigDecimal exempt(PayRule rule, BigDecimal amount, Map<String, BigDecimal> exemptionsLeft) {
        if (rule.taxTreatment() == TaxTreatment.EXEMPT) {
            return amount;
        }
        if (rule.taxTreatment() != TaxTreatment.EXEMPT_UP_TO) {
            return BigDecimal.ZERO;
        }
        String param = rule.exemptParam();
        BigDecimal limit = param == null ? rule.exemptAmount() : exemptionsLeft.get(param);
        if (limit == null) {
            error("Khoản " + rule.code() + ": thiếu mức miễn thuế.");
            return BigDecimal.ZERO;
        }
        BigDecimal exempt = amount.min(limit);
        if (param != null) {
            exemptionsLeft.put(param, limit.subtract(exempt));
        }
        return exempt;
    }

    private void checkUnknown(Map<String, BigDecimal> amounts, PayAppliesTo appliesTo, String where) {
        amounts.keySet().stream()
                .filter(code -> !SystemPayComponent.ADJUSTMENT.name().equals(code))
                .filter(code -> setup.rules().stream()
                        .noneMatch(rule ->
                                rule.appliesTo() == appliesTo && rule.code().equals(code)))
                .sorted()
                .forEach(code -> error(where + " có khoản " + code + " nhưng khoản này không hiệu lực trong tháng."));
    }

    // Bước 6: bảo hiểm

    private record Contribution(BigDecimal socialBase, BigDecimal healthBase, BigDecimal unemploymentBase) {
        static final Contribution NONE = new Contribution(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** Lương đóng theo hợp đồng đầu tháng, không nhân với công. */
    private Contribution contribution(PayslipResult.Days days) {
        PayrollParams.Insurance rates = setup.params().insurance();
        if (person.terms().isEmpty()) {
            return Contribution.NONE;
        }
        Boolean chosen = person.contribute();
        boolean contributes = chosen == null ? days.unpaid().compareTo(rates.noContributionDays()) < 0 : chosen;
        if (!contributes) {
            return Contribution.NONE;
        }
        Terms terms = person.terms().getFirst();
        BigDecimal wage = terms.wage().add(contractAmounts(terms, PayRule::insurable));
        BigDecimal capped =
                wage.max(rates.referenceLevel()).min(rates.referenceLevel().multiply(rates.wageCapMultiple()));
        BigDecimal unemployment = BigDecimal.ZERO;
        if (terms.unemploymentInsurance()) {
            BigDecimal minimum = minimumWage();
            if (minimum == null) {
                error("Chưa khai vùng lương của đơn vị nên không tính được trần đóng BHTN.");
            } else {
                unemployment = wage.min(minimum.multiply(rates.unemploymentCapMultiple()));
            }
        }
        return new Contribution(
                terms.socialInsurance() ? Amounts.vnd(capped) : BigDecimal.ZERO,
                terms.healthInsurance() ? Amounts.vnd(capped) : BigDecimal.ZERO,
                Amounts.vnd(unemployment));
    }

    private BigDecimal contractAmounts(Terms terms, Predicate<PayRule> filter) {
        return sum(
                setup.rules().stream()
                        .filter(rule -> rule.appliesTo() == PayAppliesTo.CONTRACT)
                        .filter(filter)
                        .toList(),
                rule -> terms.allowances().getOrDefault(rule.code(), BigDecimal.ZERO));
    }

    private void insurance(Contribution base) {
        PayrollParams.Insurance rates = setup.params().insurance();
        contribute(SystemPayComponent.SI_EMPLOYEE, base.socialBase(), rates.pensionEmployee());
        contribute(SystemPayComponent.HI_EMPLOYEE, base.healthBase(), rates.healthEmployee());
        contribute(SystemPayComponent.UI_EMPLOYEE, base.unemploymentBase(), rates.unemploymentEmployee());
        contribute(SystemPayComponent.SI_PENSION_EMPLOYER, base.socialBase(), rates.pensionEmployer());
        contribute(SystemPayComponent.SI_SICKNESS_EMPLOYER, base.socialBase(), rates.sicknessEmployer());
        contribute(SystemPayComponent.SI_ACCIDENT_EMPLOYER, base.socialBase(), rates.accidentEmployer());
        contribute(SystemPayComponent.HI_EMPLOYER, base.healthBase(), rates.healthEmployer());
        contribute(SystemPayComponent.UI_EMPLOYER, base.unemploymentBase(), rates.unemploymentEmployer());
        contribute(SystemPayComponent.UNION_FEE, base.socialBase(), rates.unionFee());
    }

    private void contribute(SystemPayComponent component, BigDecimal base, BigDecimal ratePercent) {
        system(component, Amounts.vndPercentOf(base, ratePercent), BigDecimal.ZERO);
    }

    // Bước 7 và 8: thuế, thực nhận

    private PayslipResult.Totals totals(Contribution contribution) {
        BigDecimal gross = total(PayComponentKind.EARNING);
        BigDecimal exempt = sum(lines, Line::exempt);
        BigDecimal insurance = value(SystemPayComponent.SI_EMPLOYEE)
                .add(value(SystemPayComponent.HI_EMPLOYEE))
                .add(value(SystemPayComponent.UI_EMPLOYEE));
        BigDecimal otherDeductions = total(PayComponentKind.DEDUCTION).subtract(insurance);
        BigDecimal taxable = taxable(gross.subtract(exempt), insurance).max(BigDecimal.ZERO);
        BigDecimal tax = tax(taxable);
        system(SystemPayComponent.INCOME_TAX, tax, BigDecimal.ZERO);
        system(SystemPayComponent.ADVANCE, person.advance(), BigDecimal.ZERO);
        BigDecimal net = gross.subtract(insurance)
                .subtract(tax)
                .subtract(otherDeductions)
                .subtract(person.advance());
        if (net.signum() < 0) {
            error("Thực nhận âm; hoãn bớt khoản trừ sang tháng sau.");
        }
        return new PayslipResult.Totals(
                gross,
                exempt,
                contribution.socialBase().max(contribution.healthBase()),
                contribution.unemploymentBase(),
                insurance,
                taxable,
                tax,
                person.advance(),
                otherDeductions,
                net,
                total(PayComponentKind.EMPLOYER_COST));
    }

    private BigDecimal taxable(BigDecimal income, BigDecimal insurance) {
        PayrollParams.Tax tax = setup.params().tax();
        if (person.terms().isEmpty()) {
            return BigDecimal.ZERO;
        }
        return switch (lastTerms().taxMethod()) {
            case PROGRESSIVE ->
                income.subtract(insurance)
                        .subtract(tax.selfDeduction())
                        .subtract(tax.dependentDeduction().multiply(BigDecimal.valueOf(person.dependents())));
            case FLAT, FLAT_COMMITTED, NON_RESIDENT -> income;
        };
    }

    private BigDecimal tax(BigDecimal taxable) {
        PayrollParams.Tax tax = setup.params().tax();
        if (person.terms().isEmpty()) {
            return BigDecimal.ZERO;
        }
        return switch (lastTerms().taxMethod()) {
            case PROGRESSIVE -> IncomeTax.progressive(taxable, tax.brackets(), 1);
            case FLAT ->
                taxable.compareTo(tax.flatThreshold()) < 0
                        ? BigDecimal.ZERO
                        : Amounts.vndPercentOf(taxable, tax.flatRate());
            case FLAT_COMMITTED -> BigDecimal.ZERO;
            case NON_RESIDENT -> Amounts.vndPercentOf(taxable, tax.nonResidentRate());
        };
    }

    // Phần dùng chung

    private Terms lastTerms() {
        return person.terms().getLast();
    }

    private void system(SystemPayComponent component, BigDecimal amount, BigDecimal exempt) {
        if (amount.signum() != 0) {
            add(new Line(component.name(), component.kind(), amount, exempt, null, null, null));
        }
    }

    private void add(Line line) {
        lines.add(line);
        values.merge(line.code(), line.amount(), BigDecimal::add);
    }

    private void put(PayVariable variable, BigDecimal value) {
        values.put(variable.name(), value);
    }

    private BigDecimal value(SystemPayComponent component) {
        return values.getOrDefault(component.name(), BigDecimal.ZERO);
    }

    private BigDecimal total(PayComponentKind kind) {
        return sum(lines.stream().filter(line -> line.kind() == kind).toList(), Line::amount);
    }

    private static <T> BigDecimal sum(List<T> items, Function<T, BigDecimal> amount) {
        return items.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private void error(String message) {
        issues.add(new Issue(Severity.ERROR, message));
    }

    private void warning(String message) {
        issues.add(new Issue(Severity.WARNING, message));
    }
}
