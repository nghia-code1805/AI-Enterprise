package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.contract.TaxMethod;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;

/**
 * Tổng hợp thuế TNCN cả năm của từng người (Q-23): bảng lương đã ghi sổ có <b>ngày trả</b> trong năm cộng số lũy kế đầu kỳ. Tính lúc xem,
 * không lưu; phần nộp thừa hay còn thiếu thì nhân sự đưa vào bảng lương sau.
 */
@Service
@Transactional(readOnly = true)
public class IncomeTaxSummaries {

    // Hai bảng lương trả trong cùng một tháng chỉ tính người phụ thuộc của tháng đó một lần.
    private static final String ROWS = """
            with slips as (
                select s.employee_id, date_trunc('month', p.pay_date) as paid_month, s.gross - s.exempt as income,
                       s.employee_insurance, s.income_tax, s.dependents,
                       s.snapshot #>> '{input,terms,-1,taxMethod}' as tax_method
                from hr.payslip s join hr.payroll p on p.id = s.payroll_id
                where p.status = 'POSTED' and p.reversal_of_id is null and p.pay_date between :from and :to
                  and not exists (select 1 from hr.payroll r where r.reversal_of_id = p.id and r.status = 'POSTED')
            ), totals as (
                select employee_id, sum(income) as income, sum(employee_insurance) as insurance, sum(income_tax) as tax,
                       array_agg(distinct tax_method) filter (where tax_method is not null) as tax_methods
                from slips group by employee_id
            ), dependents as (
                select employee_id, sum(people) as months
                from (select employee_id, paid_month, max(dependents) as people from slips group by 1, 2) m
                group by employee_id
            )
            select e.id, e.code, e.full_name, t.tax_methods, coalesce(t.income, 0) as income,
                   coalesce(t.insurance, 0) as insurance, coalesce(t.tax, 0) as tax, coalesce(d.months, 0) as months,
                   o.id as opening_id, o.taxable_income, o.employee_insurance, o.tax_withheld, o.dependent_months,
                   o.overtime_hours
            from hr.employee e
            left join totals t on t.employee_id = e.id
            left join dependents d on d.employee_id = e.id
            left join hr.tax_opening o on o.employee_id = e.id and o.tax_year = :year
            where t.employee_id is not null or o.id is not null
            order by lower(e.code)
            """;

    private final JdbcClient jdbc;
    private final PayrollParamsReader params;

    IncomeTaxSummaries(JdbcClient jdbc, PayrollParamsReader params) {
        this.jdbc = jdbc;
        this.params = params;
    }

    /** Số lũy kế trước khi dùng MEP, đã nằm trong các số cả năm. */
    public record TaxOpeningView(
            BigDecimal taxableIncome,
            BigDecimal employeeInsurance,
            BigDecimal taxWithheld,
            int dependentMonths,
            BigDecimal overtimeHours) {}

    /**
     * @param taxable    thu nhập tính thuế cả năm
     * @param difference thuế cả năm trừ thuế đã khấu trừ: dương là còn phải nộp, âm là nộp thừa
     */
    public record AnnualTaxView(
            BigDecimal selfDeduction,
            BigDecimal dependentDeduction,
            BigDecimal taxable,
            BigDecimal tax,
            BigDecimal difference) {}

    /**
     * Một người trong một năm.
     *
     * @param taxMethods    các cách khấu trừ đã dùng ở bảng lương trong năm
     * @param taxableIncome thu nhập chịu thuế, trước khi trừ bảo hiểm và giảm trừ
     * @param annual        thuế tính lại cả năm; trống với người có tháng tính theo diện không cư trú
     */
    public record IncomeTaxSummaryView(
            UUID employeeId,
            String employeeCode,
            String employeeName,
            List<TaxMethod> taxMethods,
            BigDecimal taxableIncome,
            BigDecimal employeeInsurance,
            BigDecimal taxWithheld,
            long dependentMonths,
            @Nullable AnnualTaxView annual,
            @Nullable TaxOpeningView opening) {}

    /** Theo mã nhân viên. */
    @PreAuthorize("hasAuthority('hr.salary:read')")
    public PageResult<IncomeTaxSummaryView> page(int year, PageQuery query) {
        List<IncomeTaxSummaryView> all = rows(year);
        if (query.sort().stream().anyMatch(Sort.Order::isDescending)) {
            Collections.reverse(all);
        }
        List<IncomeTaxSummaryView> page = all.stream()
                .skip((long) query.page() * query.size())
                .limit(query.size())
                .toList();
        return PageResult.of(new PageImpl<>(page, query.toPageable(), all.size()));
    }

    @PreAuthorize("hasAuthority('hr.payroll:export') and hasAuthority('hr.salary:read')")
    public List<IncomeTaxSummaryView> export(int year) {
        return rows(year);
    }

    private List<IncomeTaxSummaryView> rows(int year) {
        LocalDate yearEnd = LocalDate.of(year, 12, 31);
        PayrollParams.Tax tax = params.tax(yearEnd, List.of());
        return jdbc.sql(ROWS)
                .param("year", year)
                .param("from", LocalDate.of(year, 1, 1))
                .param("to", yearEnd)
                .query((rs, n) -> row(rs, tax))
                .list();
    }

    private static IncomeTaxSummaryView row(ResultSet rs, PayrollParams.Tax params) throws SQLException {
        TaxOpeningView opening = rs.getObject("opening_id") == null
                ? null
                : new TaxOpeningView(
                        rs.getBigDecimal("taxable_income"),
                        rs.getBigDecimal("employee_insurance"),
                        rs.getBigDecimal("tax_withheld"),
                        rs.getInt("dependent_months"),
                        rs.getBigDecimal("overtime_hours"));
        BigDecimal income = rs.getBigDecimal("income");
        BigDecimal insurance = rs.getBigDecimal("insurance");
        BigDecimal withheld = rs.getBigDecimal("tax");
        long months = rs.getLong("months");
        if (opening != null) {
            income = income.add(opening.taxableIncome());
            insurance = insurance.add(opening.employeeInsurance());
            withheld = withheld.add(opening.taxWithheld());
            months += opening.dependentMonths();
        }
        List<TaxMethod> methods = methods(rs.getArray("tax_methods"));
        return new IncomeTaxSummaryView(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("full_name"),
                methods,
                income,
                insurance,
                withheld,
                months,
                methods.contains(TaxMethod.NON_RESIDENT)
                        ? null
                        : annual(AnnualIncomeTax.of(income, insurance, months, withheld, params)),
                opening);
    }

    private static AnnualTaxView annual(AnnualIncomeTax.Result result) {
        return new AnnualTaxView(
                result.selfDeduction(),
                result.dependentDeduction(),
                result.taxable(),
                result.tax(),
                result.difference());
    }

    private static List<TaxMethod> methods(@Nullable Array names) throws SQLException {
        return names == null
                ? List.of()
                : Arrays.stream((String[]) names.getArray())
                        .map(TaxMethod::valueOf)
                        .toList();
    }
}
