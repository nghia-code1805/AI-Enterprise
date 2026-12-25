package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.calendar.PayrollSetting;
import vn.mep.hr.internal.calendar.WageRegionCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;

/** Đọc tham số pháp lý cho {@link PayrollCalculator}. */
@Component
class PayrollParamsReader {

    /** Số bậc của biểu thuế lũy tiến. */
    private static final int BRACKETS = 5;

    private final PlatformApi platform;

    PayrollParamsReader(PlatformApi platform) {
        this.platform = platform;
    }

    /**
     * @param monthEnd     ngày cuối tháng lương: bảo hiểm, lương tối thiểu, làm thêm
     * @param payDate      ngày trả dự kiến: thuế, giảm trừ, mức miễn thuế
     * @param exemptParams khóa mức miễn thuế mà các khoản lương dùng
     * @throws BusinessException {@code LEGAL_PARAM_NOT_FOUND} khi thiếu một tham số
     */
    @Transactional(propagation = Propagation.MANDATORY)
    PayrollParams read(
            LocalDate monthEnd, LocalDate payDate, PayrollSetting.Content setting, Collection<String> exemptParams) {
        Function<String, BigDecimal> month =
                key -> platform.legalParam(key, null, monthEnd).value();
        Map<WageRegionCode, BigDecimal> minimumWages = new EnumMap<>(WageRegionCode.class);
        for (WageRegionCode region : WageRegionCode.values()) {
            minimumWages.put(
                    region,
                    platform.legalParam("min_wage.monthly", region.name(), monthEnd)
                            .value());
        }
        return new PayrollParams(
                new PayrollParams.Insurance(
                        month.apply("si.pension_survivor.employee"),
                        month.apply("si.pension_survivor.employer"),
                        month.apply("si.sickness_maternity.employer"),
                        month.apply(
                                setting.reducedAccidentRate()
                                        ? "si.work_accident.employer_reduced"
                                        : "si.work_accident.employer"),
                        month.apply("hi.employee"),
                        month.apply("hi.employer"),
                        month.apply("ui.employee"),
                        month.apply("ui.employer"),
                        month.apply("union_fee.employer"),
                        month.apply("si.reference_level"),
                        month.apply("si.wage_cap.multiple"),
                        month.apply("ui.wage_cap.multiple"),
                        month.apply("si.no_contribution.unpaid_days"),
                        minimumWages),
                new PayrollParams.Overtime(
                        month.apply("overtime.weekday"),
                        month.apply("overtime.weekly_rest"),
                        month.apply("overtime.holiday"),
                        month.apply("night.allowance"),
                        month.apply("night.overtime_extra"),
                        month.apply("overtime.limit.month"),
                        month.apply(
                                setting.extendedOvertime() ? "overtime.limit.year_extended" : "overtime.limit.year")),
                tax(payDate, exemptParams));
    }

    /** Phần thuế, tra theo {@code date}. */
    @Transactional(propagation = Propagation.MANDATORY)
    PayrollParams.Tax tax(LocalDate date, Collection<String> exemptParams) {
        Function<String, BigDecimal> tax =
                key -> platform.legalParam(key, null, date).value();
        return new PayrollParams.Tax(
                tax.apply("pit.deduction.self"),
                tax.apply("pit.deduction.dependent"),
                brackets(tax),
                tax.apply("pit.flat.rate"),
                tax.apply("pit.flat.threshold"),
                tax.apply("pit.non_resident.rate"),
                exemptParams.stream().distinct().collect(Collectors.toMap(key -> key, tax)));
    }

    private static List<IncomeTax.Bracket> brackets(Function<String, BigDecimal> tax) {
        return IntStream.rangeClosed(1, BRACKETS)
                .mapToObj(n -> new IncomeTax.Bracket(
                        tax.apply("pit.bracket." + n + ".floor"), tax.apply("pit.bracket." + n + ".rate")))
                .toList();
    }
}
