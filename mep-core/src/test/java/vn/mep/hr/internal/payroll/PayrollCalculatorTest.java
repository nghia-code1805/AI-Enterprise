package vn.mep.hr.internal.payroll;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.WageRegionCode;
import vn.mep.hr.internal.contract.TaxMethod;
import vn.mep.hr.internal.contract.WageType;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.hr.internal.paycomponent.Formula;
import vn.mep.hr.internal.paycomponent.FormulaGraph;
import vn.mep.hr.internal.paycomponent.PayAppliesTo;
import vn.mep.hr.internal.paycomponent.PayComponentKind;
import vn.mep.hr.internal.paycomponent.PayRule;
import vn.mep.hr.internal.paycomponent.TaxTreatment;
import vn.mep.hr.internal.payroll.PayrollInputs.Day;
import vn.mep.hr.internal.payroll.PayrollInputs.Person;
import vn.mep.hr.internal.payroll.PayrollInputs.Piecework;
import vn.mep.hr.internal.payroll.PayrollInputs.Setup;
import vn.mep.hr.internal.payroll.PayrollInputs.Terms;

/** Số mong đợi lấy từ mục 3 và 5 của docs/phases/gd4/data/README.md (tính tay): test đỏ thì đối chiếu lại, không sửa số. */
class PayrollCalculatorTest {

    private static final YearMonth MONTH = YearMonth.of(2027, 1);
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private static final PayRule MEAL = earning(
            "MEAL", PayAppliesTo.CONTRACT, "AMOUNT", TaxTreatment.EXEMPT_UP_TO, "pit.exempt.meal", false, false);
    private static final PayRule DUTY = earning(
            "DUTY",
            PayAppliesTo.CONTRACT,
            "AMOUNT * PAID_DAYS / STANDARD_DAYS",
            TaxTreatment.TAXABLE,
            null,
            true,
            true);
    private static final PayRule DILIGENCE = earning(
            "DILIGENCE",
            PayAppliesTo.CONTRACT,
            "IF(UNPAID_DAYS = 0, AMOUNT, 0)",
            TaxTreatment.TAXABLE,
            null,
            false,
            false);
    private static final PayRule SALES_BONUS =
            earning("SALES_BONUS", PayAppliesTo.INPUT, "AMOUNT", TaxTreatment.TAXABLE, null, false, false);

    private static PayRule earning(
            String code,
            PayAppliesTo appliesTo,
            String formula,
            TaxTreatment tax,
            @Nullable String exemptParam,
            boolean insurable,
            boolean overtimeBase) {
        return new PayRule(
                code,
                code,
                PayComponentKind.EARNING,
                appliesTo,
                Formula.parse(formula),
                tax,
                exemptParam,
                null,
                insurable,
                overtimeBase,
                null);
    }

    private static BigDecimal vnd(long value) {
        return BigDecimal.valueOf(value);
    }

    private static PayrollParams params(long referenceLevel, long minimumWage) {
        return new PayrollParams(
                new PayrollParams.Insurance(
                        vnd(8),
                        vnd(14),
                        vnd(3),
                        new BigDecimal("0.5"),
                        new BigDecimal("1.5"),
                        vnd(3),
                        vnd(1),
                        vnd(1),
                        vnd(2),
                        vnd(referenceLevel),
                        vnd(20),
                        vnd(20),
                        vnd(14),
                        Map.of(WageRegionCode.I, vnd(minimumWage))),
                new PayrollParams.Overtime(vnd(150), vnd(200), vnd(300), vnd(30), vnd(20), vnd(40), vnd(200)),
                new PayrollParams.Tax(
                        vnd(15_500_000),
                        vnd(6_200_000),
                        BRACKETS,
                        vnd(10),
                        vnd(5_000_000),
                        vnd(20),
                        Map.of("pit.exempt.meal", vnd(1_200_000))));
    }

    private static final List<IncomeTax.Bracket> BRACKETS = List.of(
            new IncomeTax.Bracket(vnd(0), vnd(5)),
            new IncomeTax.Bracket(vnd(10_000_000), vnd(10)),
            new IncomeTax.Bracket(vnd(30_000_000), vnd(20)),
            new IncomeTax.Bracket(vnd(60_000_000), vnd(30)),
            new IncomeTax.Bracket(vnd(100_000_000), vnd(35)));

    private static Setup setup(PayRule... extra) {
        return setup(params(2_530_000, 5_700_000), extra);
    }

    private static Setup setup(PayrollParams params, PayRule... extra) {
        List<PayRule> rules = new ArrayList<>(List.of(MEAL, DUTY, DILIGENCE, SALES_BONUS));
        rules.addAll(List.of(extra));
        return new Setup(MONTH, vnd(26), vnd(26), vnd(8), FormulaGraph.ordered(rules), params);
    }

    /** Người dựng dần bằng các hàm {@code with…}; mặc định đủ 25 ngày làm và ngày lễ 01/01. */
    private static final class Builder {
        private WageType wageType = WageType.TIME;
        private long wage;
        private TaxMethod taxMethod = TaxMethod.PROGRESSIVE;
        private boolean insured = true;
        private LocalDate from = MONTH.atDay(1);
        private Map<String, BigDecimal> allowances = Map.of();
        private Map<String, BigDecimal> inputs = Map.of();
        private List<Day> days = fullMonth(MONTH.atDay(1));
        private List<Piecework> piecework = List.of();
        private int dependents;
        private long advance;
        private long overtimeBefore;
        private @Nullable Boolean contribute;

        Builder(long wage) {
            this.wage = wage;
        }

        Person build() {
            Terms terms = new Terms(
                    from, MONTH.atEndOfMonth(), wageType, vnd(wage), taxMethod, insured, insured, insured, allowances);
            return person(List.of(terms));
        }

        Person person(List<Terms> terms) {
            return new Person(
                    from,
                    WageRegionCode.I,
                    terms,
                    days,
                    piecework,
                    inputs,
                    dependents,
                    vnd(overtimeBefore),
                    contribute,
                    vnd(advance));
        }
    }

    private static Day work(LocalDate date) {
        return new Day(date, DayType.NORMAL, vnd(8), ZERO, ZERO, ZERO, null, ZERO);
    }

    private static Day leave(LocalDate date, DayType dayType, LeaveType type) {
        return new Day(date, dayType, ZERO, ZERO, ZERO, ZERO, type, BigDecimal.ONE);
    }

    private static Day overtime(Day day, long night, long daytimeOvertime, long nightOvertime) {
        return new Day(
                day.date(),
                day.dayType(),
                day.workHours(),
                vnd(night),
                vnd(daytimeOvertime),
                vnd(nightOvertime),
                day.leaveType(),
                day.leaveDays());
    }

    private static List<Day> fullMonth(LocalDate from) {
        List<Day> days = new ArrayList<>();
        from.datesUntil(MONTH.atEndOfMonth().plusDays(1))
                .filter(date -> date.getDayOfWeek() != DayOfWeek.SUNDAY)
                .forEach(date -> days.add(
                        date.getDayOfMonth() == 1 ? leave(date, DayType.HOLIDAY, LeaveType.HOLIDAY) : work(date)));
        return days;
    }

    /** Thay dòng cùng ngày, hoặc thêm dòng mới (làm thêm ngày nghỉ). */
    private static void put(List<Day> days, Day day) {
        days.removeIf(other -> other.date().equals(day.date()));
        days.add(day);
    }

    private static PayslipResult calculate(Builder builder, PayRule... extra) {
        return PayrollCalculator.calculate(setup(extra), builder.build());
    }

    private static void assertTotals(
            PayslipResult result,
            long gross,
            long exempt,
            long insurance,
            long taxable,
            long tax,
            long net,
            long employer) {
        assertThat(result.issues().stream().filter(i -> i.severity() == PayslipResult.Severity.ERROR))
                .isEmpty();
        PayslipResult.Totals totals = result.totals();
        assertThat(List.of(
                        totals.gross(),
                        totals.exempt(),
                        totals.employeeInsurance(),
                        totals.taxable(),
                        totals.tax(),
                        totals.net(),
                        totals.employerCost()))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(
                        vnd(gross), vnd(exempt), vnd(insurance), vnd(taxable), vnd(tax), vnd(net), vnd(employer));
    }

    @Test
    void nv01IsTheExampleOfTheSpecification() {
        PayslipResult result = calculate(new Builder(20_000_000));
        assertTotals(result, 20_000_000, 0, 2_100_000, 2_400_000, 120_000, 17_780_000, 4_700_000);
        assertThat(result.amountOf("SI_EMPLOYEE")).isEqualByComparingTo("1600000");
        assertThat(result.amountOf("HI_EMPLOYEE")).isEqualByComparingTo("300000");
        assertThat(result.amountOf("UI_EMPLOYEE")).isEqualByComparingTo("200000");
        assertThat(result.amountOf("UNION_FEE")).isEqualByComparingTo("400000");
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void nv02MealIsExemptUpToTheLegalLimit() {
        Builder nv02 = new Builder(30_000_000);
        nv02.allowances = Map.of("MEAL", vnd(1_500_000));
        nv02.inputs = Map.of("SALES_BONUS", vnd(5_000_000));
        nv02.dependents = 1;
        assertTotals(calculate(nv02), 36_500_000, 1_200_000, 3_150_000, 10_450_000, 545_000, 32_805_000, 7_050_000);
    }

    @Test
    void nv03HitsTheSocialInsuranceCapOnly() {
        Builder nv03 = new Builder(60_000_000);
        nv03.dependents = 2;
        PayslipResult result = calculate(nv03);
        assertTotals(result, 60_000_000, 0, 5_407_000, 26_693_000, 2_169_300, 52_423_700, 11_985_000);
        assertThat(result.totals().socialBase()).isEqualByComparingTo("50600000");
        assertThat(result.totals().unemploymentBase()).isEqualByComparingTo("60000000");
    }

    private static Builder nv04() {
        Builder nv04 = new Builder(10_400_000);
        nv04.allowances = Map.of("DUTY", vnd(1_040_000), "DILIGENCE", vnd(500_000));
        put(nv04.days, leave(LocalDate.of(2027, 1, 4), DayType.NORMAL, LeaveType.ANNUAL));
        put(nv04.days, leave(LocalDate.of(2027, 1, 5), DayType.NORMAL, LeaveType.UNPAID));
        put(nv04.days, overtime(work(LocalDate.of(2027, 1, 6)), 0, 4, 2));
        put(nv04.days, overtime(work(LocalDate.of(2027, 1, 7)), 0, 6, 0));
        put(nv04.days, overtime(work(LocalDate.of(2027, 1, 8)), 0, 0, 4));
        put(nv04.days, overtime(work(LocalDate.of(2027, 1, 11)), 8, 0, 0));
        put(nv04.days, overtime(work(LocalDate.of(2027, 1, 12)), 8, 0, 0));
        put(nv04.days, new Day(LocalDate.of(2027, 1, 10), DayType.REST, ZERO, ZERO, vnd(8), ZERO, null, ZERO));
        put(nv04.days, overtime(leave(MONTH.atDay(1), DayType.HOLIDAY, LeaveType.HOLIDAY), 0, 8, 0));
        return nv04;
    }

    @Test
    void nv04PaysEveryKindOfOvertime() {
        PayslipResult result = calculate(nv04());
        assertTotals(result, 14_960_000, 3_960_000, 1_201_200, 0, 0, 13_758_800, 2_688_400);
        assertThat(result.amountOf("TIME_WAGE")).isEqualByComparingTo("10000000");
        assertThat(result.amountOf("DUTY")).isEqualByComparingTo("1000000");
        assertThat(result.amountOf("DILIGENCE")).isZero();
        assertThat(result.amountOf("OVERTIME")).isEqualByComparingTo("3696000");
        assertThat(result.amountOf("NIGHT_ALLOWANCE")).isEqualByComparingTo("264000");
        assertThat(result.totals().socialBase()).isEqualByComparingTo("11440000");
        assertThat(result.days().paid()).isEqualByComparingTo("25");
        assertThat(result.days().unpaid()).isEqualByComparingTo("1");
        assertThat(result.days().nightHours()).isEqualByComparingTo("22");
    }

    @Test
    void nightOvertimeOnRestDaysAndHolidaysAddsToTheDaytimePrice() {
        Builder person = new Builder(20_800_000);
        put(person.days, new Day(LocalDate.of(2027, 1, 10), DayType.REST, ZERO, ZERO, ZERO, vnd(1), null, ZERO));
        assertThat(calculate(person).amountOf("OVERTIME")).as("200 + 30 + 40").isEqualByComparingTo("270000");
        put(person.days, new Day(LocalDate.of(2027, 1, 10), DayType.HOLIDAY, ZERO, ZERO, ZERO, vnd(1), null, ZERO));
        assertThat(calculate(person).amountOf("OVERTIME")).as("300 + 30 + 60").isEqualByComparingTo("390000");
    }

    private static final UUID WORKSHOP = UUID.randomUUID();

    private static Piecework pieces(long amount) {
        return new Piecework(WORKSHOP, UUID.randomUUID(), vnd(amount));
    }

    @Test
    void nv05PieceworkerGetsHolidayPayAndTheOvertimePremium() {
        Builder nv05 = new Builder(7_800_000);
        nv05.wageType = WageType.PIECEWORK;
        nv05.allowances = Map.of("DILIGENCE", vnd(500_000));
        nv05.piecework = List.of(pieces(5_000_000), pieces(1_000_000), pieces(3_000_000));
        put(nv05.days, overtime(work(LocalDate.of(2027, 1, 6)), 0, 4, 0));
        put(nv05.days, overtime(work(LocalDate.of(2027, 1, 7)), 0, 6, 0));
        PayslipResult result = calculate(nv05);
        assertTotals(result, 10_014_286, 214_286, 819_000, 0, 0, 9_195_286, 1_833_000);
        assertThat(result.amountOf("TIME_WAGE")).isEqualByComparingTo("300000");
        assertThat(result.lines().stream().filter(line -> line.code().equals("PIECEWORK")))
                .hasSize(3);
    }

    @Test
    void nv06StartingLateContributesNothing() {
        Builder nv06 = new Builder(7_800_000);
        nv06.wageType = WageType.PIECEWORK;
        nv06.from = LocalDate.of(2027, 1, 18);
        nv06.days = fullMonth(nv06.from);
        nv06.piecework = List.of(pieces(5_400_000));
        PayslipResult result = calculate(nv06);
        assertTotals(result, 5_400_000, 0, 0, 0, 0, 5_400_000, 0);
        assertThat(result.days().unpaid()).isEqualByComparingTo("14");

        nv06.contribute = true;
        assertThat(calculate(nv06).totals().employeeInsurance())
                .as("nhân sự chọn vẫn đóng")
                .isEqualByComparingTo("819000");
    }

    @Test
    void nv07ShortContractPaysTenPercent() {
        Builder nv07 = new Builder(6_000_000);
        nv07.insured = false;
        nv07.taxMethod = TaxMethod.FLAT;
        assertTotals(calculate(nv07), 6_000_000, 0, 0, 6_000_000, 600_000, 5_400_000, 0);
    }

    @Test
    void nv08OvertimeBeyondTheLimitIsTaxed() {
        Builder nv08 = new Builder(20_800_000);
        nv08.advance = 2_000_000;
        for (int day = 4; day <= 8; day++) {
            put(nv08.days, overtime(work(LocalDate.of(2027, 1, day)), 0, 10, 0));
        }
        PayslipResult result = calculate(nv08);
        assertTotals(result, 28_300_000, 6_000_000, 2_184_000, 4_616_000, 230_800, 23_885_200, 4_888_000);
        assertThat(result.issues())
                .singleElement()
                .satisfies(issue -> assertThat(issue.message()).contains("vượt giới hạn 10 giờ"));

        nv08.overtimeBefore = 170;
        assertThat(calculate(nv08).totals().exempt())
                .as("năm đã 170 giờ, chỉ còn 30")
                .isEqualByComparingTo("4500000");
    }

    @ParameterizedTest
    @CsvSource({
        "2530000, 5310000, 50600000, 106200000, 5869000, 20089300, 94041700",
        "2530000, 5700000, 50600000, 114000000, 5947000, 20065900, 93987100"
    })
    void parametersChangeWithTheMonth(
            long reference, long minimum, long socialBase, long unemploymentBase, long insurance, long tax, long net) {
        PayslipResult result =
                PayrollCalculator.calculate(setup(params(reference, minimum)), new Builder(120_000_000).build());
        assertThat(result.totals().socialBase()).isEqualByComparingTo(vnd(socialBase));
        assertThat(result.totals().unemploymentBase()).isEqualByComparingTo(vnd(unemploymentBase));
        assertThat(result.totals().employeeInsurance()).isEqualByComparingTo(vnd(insurance));
        assertThat(result.totals().tax()).isEqualByComparingTo(vnd(tax));
        assertThat(result.totals().net()).isEqualByComparingTo(vnd(net));
    }

    @Test
    void theOldReferenceLevelStillAppliesToJune2026() {
        PayslipResult result =
                PayrollCalculator.calculate(setup(params(2_340_000, 5_310_000)), new Builder(60_000_000).build());
        assertThat(result.totals().socialBase()).isEqualByComparingTo("46800000");
        assertThat(result.totals().employeeInsurance()).isEqualByComparingTo("5046000");
    }

    @Test
    void socialInsuranceIsNeverBelowTheReferenceLevel() {
        PayslipResult result = calculate(new Builder(2_000_000));
        assertThat(result.totals().socialBase()).isEqualByComparingTo("2530000");
        assertThat(result.totals().unemploymentBase()).isEqualByComparingTo("2000000");
    }

    @ParameterizedTest
    @CsvSource({
        "FLAT, 5000000, 500000",
        "FLAT, 4999999, 0",
        "FLAT_COMMITTED, 6000000, 0",
        "NON_RESIDENT, 30000000, 6000000"
    })
    void otherTaxMethods(TaxMethod method, long income, long tax) {
        Builder person = new Builder(income);
        person.insured = false;
        person.taxMethod = method;
        assertThat(calculate(person).totals().tax()).isEqualByComparingTo(vnd(tax));
    }

    @Test
    void yearlyBracketsAreTwelveTimesTheMonthlyOnes() {
        assertThat(IncomeTax.progressive(vnd(78_800_000), BRACKETS, 12)).isEqualByComparingTo("3940000");
        assertThat(IncomeTax.progressive(vnd(52_400_000), BRACKETS, 1)).isEqualByComparingTo("6980000");
        assertThat(IncomeTax.progressive(vnd(110_000_000), BRACKETS, 1)).isEqualByComparingTo("24000000");
    }

    @Test
    void aBrokenFormulaIsThePersonsOwnError() {
        PayRule broken = earning("BROKEN", PayAppliesTo.INPUT, "AMOUNT / 0", TaxTreatment.TAXABLE, null, false, false);
        Builder person = new Builder(20_000_000);
        assertThat(calculate(person, broken).hasErrors())
                .as("không được nhập số thì không tính")
                .isFalse();
        person.inputs = Map.of("BROKEN", vnd(1));
        PayslipResult result = calculate(person, broken);
        assertThat(result.issues())
                .containsExactly(new PayslipResult.Issue(PayslipResult.Severity.ERROR, "Khoản BROKEN: Chia cho 0."));
        assertThat(result.totals().gross()).isEqualByComparingTo("20000000");
    }

    @Test
    void componentsReadOneAnotherInOrder() {
        PayRule first =
                earning("Z_BASE", PayAppliesTo.ALL, "CONTRACT_WAGE / 100", TaxTreatment.TAXABLE, null, false, false);
        PayRule second =
                earning("A_TOP", PayAppliesTo.ALL, "Z_BASE * 2 + TIME_WAGE", TaxTreatment.EXEMPT, null, false, false);
        PayslipResult result = calculate(new Builder(20_000_000), second, first);
        assertThat(result.amountOf("A_TOP")).isEqualByComparingTo("20400000");
        assertThat(result.totals().exempt()).isEqualByComparingTo("20400000");
    }

    @Test
    void componentsSharingALegalLimitShareIt() {
        PayRule second = earning(
                "MEAL_NIGHT", PayAppliesTo.INPUT, "AMOUNT", TaxTreatment.EXEMPT_UP_TO, "pit.exempt.meal", false, false);
        Builder person = new Builder(20_000_000);
        person.allowances = Map.of("MEAL", vnd(1_000_000));
        person.inputs = Map.of("MEAL_NIGHT", vnd(1_000_000));
        assertThat(calculate(person, second).totals().exempt()).isEqualByComparingTo("1200000");
    }

    @Test
    void deductionsAndEmployerCostsStayOutOfIncome() {
        PayRule fee = new PayRule(
                "FEE",
                "Phí",
                PayComponentKind.DEDUCTION,
                PayAppliesTo.INPUT,
                Formula.parse("AMOUNT"),
                null,
                null,
                null,
                false,
                false,
                "3388");
        PayRule cost = new PayRule(
                "COST",
                "Chi phí",
                PayComponentKind.EMPLOYER_COST,
                PayAppliesTo.ALL,
                Formula.parse("50000"),
                null,
                null,
                null,
                false,
                false,
                "3388");
        Builder person = new Builder(20_000_000);
        person.inputs = Map.of("FEE", vnd(100_000), "ADJUSTMENT", vnd(-1_000_000));
        PayslipResult.Totals totals = calculate(person, fee, cost).totals();
        assertThat(totals.gross()).isEqualByComparingTo("19000000");
        assertThat(totals.otherDeductions()).isEqualByComparingTo("100000");
        assertThat(totals.tax()).isEqualByComparingTo("70000");
        assertThat(totals.net()).isEqualByComparingTo("16730000");
        assertThat(totals.employerCost()).isEqualByComparingTo("4750000");
    }

    @Test
    void aRaiseInTheMiddleOfTheMonthIsPaidByParts() {
        Builder person = new Builder(0);
        LocalDate raise = LocalDate.of(2027, 1, 18);
        Terms before = new Terms(
                MONTH.atDay(1),
                raise.minusDays(1),
                WageType.TIME,
                vnd(13_000_000),
                TaxMethod.PROGRESSIVE,
                true,
                true,
                true,
                Map.of());
        Terms after = new Terms(
                raise,
                MONTH.atEndOfMonth(),
                WageType.TIME,
                vnd(26_000_000),
                TaxMethod.PROGRESSIVE,
                true,
                true,
                true,
                Map.of());
        PayslipResult result = PayrollCalculator.calculate(setup(), person.person(List.of(before, after)));
        assertThat(result.lines().stream().filter(line -> line.code().equals("TIME_WAGE")))
                .extracting(PayslipResult.Line::amount)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(vnd(7_000_000), vnd(12_000_000));
        assertThat(result.totals().socialBase()).as("theo hợp đồng đầu tháng").isEqualByComparingTo("13000000");
    }

    @Test
    void missingDataBecomesAnErrorWithoutAmounts() {
        Builder noTimesheet = new Builder(20_000_000);
        noTimesheet.days = List.of();
        assertThat(calculate(noTimesheet).hasErrors()).isTrue();

        assertThat(PayrollCalculator.calculate(setup(), new Builder(1).person(List.of()))
                        .hasErrors())
                .isTrue();

        Builder unknown = new Builder(20_000_000);
        unknown.allowances = Map.of("GONE", vnd(1));
        assertThat(calculate(unknown).issues())
                .singleElement()
                .satisfies(issue -> assertThat(issue.message()).contains("GONE"));

        Builder negative = new Builder(6_000_000);
        negative.advance = 50_000_000;
        assertThat(calculate(negative).issues())
                .singleElement()
                .satisfies(issue ->
                        assertThat(issue.message()).contains("Thực nhận âm").doesNotContain("000"));
    }

    @Test
    void timeWorkersAreNotPaidForPieceworkTwice() {
        Builder person = new Builder(20_000_000);
        person.piecework = List.of(pieces(1_000_000));
        PayslipResult result = calculate(person);
        assertThat(result.totals().gross()).isEqualByComparingTo("20000000");
        assertThat(result.issues())
                .extracting(PayslipResult.Issue::severity)
                .containsExactly(PayslipResult.Severity.WARNING);
    }

    @Test
    void aFullMonthBelowTheMinimumWageIsReported() {
        Builder person = new Builder(5_000_000);
        assertThat(calculate(person).issues())
                .singleElement()
                .satisfies(issue -> assertThat(issue.message()).contains("lương tối thiểu vùng"));
    }
}
