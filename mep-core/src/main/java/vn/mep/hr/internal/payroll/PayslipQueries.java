package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.paycomponent.PayComponentKind;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;

/** Đọc kết quả tính lương. Số tiền từng người chỉ dành cho người giữ {@code hr.salary:read}; vấn đề của lần tính không nêu số tiền nên chỉ cần quyền xem bảng lương. */
@Service
@Transactional(readOnly = true)
public class PayslipQueries {

    private static final String SELECT_SLIP = """
            select s.*, e.code as employee_code, e.full_name
            from hr.payslip s join hr.employee e on e.id = s.employee_id
            where s.payroll_id = :payroll
            """;

    private final JdbcClient jdbc;
    private final MasterDataApi masterData;

    PayslipQueries(JdbcClient jdbc, MasterDataApi masterData) {
        this.jdbc = jdbc;
        this.masterData = masterData;
    }

    /** Phiếu lương, các số tổng. */
    public record PayslipView(
            UUID id,
            UUID employeeId,
            String employeeCode,
            String employeeName,
            UUID orgUnitId,
            BigDecimal workedDays,
            BigDecimal paidDays,
            BigDecimal unpaidDays,
            BigDecimal overtimeHours,
            BigDecimal nightHours,
            int dependents,
            BigDecimal gross,
            BigDecimal exempt,
            BigDecimal socialBase,
            BigDecimal unemploymentBase,
            BigDecimal employeeInsurance,
            BigDecimal taxable,
            BigDecimal incomeTax,
            BigDecimal advance,
            BigDecimal otherDeductions,
            BigDecimal net,
            BigDecimal employerCost) {}

    /** @param exempt phần không chịu thuế của khoản thu nhập */
    public record PayslipLineView(
            String componentCode,
            String name,
            PayComponentKind kind,
            BigDecimal amount,
            BigDecimal exempt,
            @Nullable String accountCode,
            @Nullable UUID orgUnitId,
            @Nullable UUID productionOrderId) {}

    public record PayslipDetailView(PayslipView payslip, List<PayslipLineView> lines) {}

    /** @param severity {@code ERROR} chặn trình, {@code WARNING} thì không */
    public record PayrollIssueView(
            UUID employeeId, String employeeCode, String employeeName, String severity, String message) {}

    /** Đầu bảng lương như bản in cần. */
    record Head(
            UUID id,
            String company,
            @Nullable String taxCode,
            YearMonth month,
            LocalDate payDate,
            @Nullable String docNo,
            DocumentStatus status) {}

    /** Giờ làm thêm, làm đêm của một người theo loại ngày, từ bản chụp mà lần tính đã dùng. */
    record Hours(UUID payslipId, String dayType, BigDecimal night, BigDecimal overtimeDay, BigDecimal overtimeNight) {}

    /** Một phiếu kèm phần đầu, để in. */
    record PrintedSlip(Head head, PayslipDetailView detail) {}

    /** Cả bảng lương, để xuất. */
    record Export(Head head, List<PayslipView> slips, Map<UUID, List<PayslipLineView>> lines, List<Hours> hours) {}

    /** Phiếu lương theo mã nhân viên. */
    @PreAuthorize("hasAuthority('hr.payroll:read') and hasAuthority('hr.salary:read')")
    public PageResult<PayslipView> page(UUID payrollId, PageQuery query) {
        head(payrollId);
        long total = jdbc.sql("select count(*) from hr.payslip where payroll_id = :payroll")
                .param("payroll", payrollId)
                .query(Long.class)
                .single();
        boolean descending = query.sort().stream().anyMatch(Sort.Order::isDescending);
        List<PayslipView> slips = jdbc.sql(SELECT_SLIP + " order by lower(e.code) " + (descending ? "desc" : "asc")
                        + " limit :size offset :offset")
                .param("payroll", payrollId)
                .param("size", query.size())
                .param("offset", query.page() * query.size())
                .query(PayslipQueries::slip)
                .list();
        return PageResult.of(new PageImpl<>(slips, query.toPageable(), total));
    }

    @PreAuthorize("hasAuthority('hr.payroll:read') and hasAuthority('hr.salary:read')")
    public PayslipDetailView detail(UUID payrollId, UUID payslipId) {
        return load(payrollId, payslipId);
    }

    /** Vấn đề của lần tính, lỗi trước cảnh báo. */
    @PreAuthorize("hasAuthority('hr.payroll:read')")
    public List<PayrollIssueView> issues(UUID payrollId) {
        head(payrollId);
        return jdbc.sql("""
                        select i.employee_id, e.code, e.full_name, i.severity, i.message
                        from hr.payroll_issue i join hr.employee e on e.id = i.employee_id
                        where i.payroll_id = :payroll order by i.severity, i.line_no
                        """)
                .param("payroll", payrollId)
                .query((rs, n) -> new PayrollIssueView(
                        rs.getObject("employee_id", UUID.class),
                        rs.getString("code"),
                        rs.getString("full_name"),
                        rs.getString("severity"),
                        rs.getString("message")))
                .list();
    }

    @PreAuthorize("hasAuthority('hr.payroll:export') and hasAuthority('hr.salary:read')")
    public PrintedSlip printed(UUID payrollId, UUID payslipId) {
        return new PrintedSlip(head(payrollId), load(payrollId, payslipId));
    }

    @PreAuthorize("hasAuthority('hr.payroll:export') and hasAuthority('hr.salary:read')")
    public Export export(UUID payrollId) {
        Head head = head(payrollId);
        List<PayslipView> slips = jdbc.sql(SELECT_SLIP + " order by lower(e.code)")
                .param("payroll", payrollId)
                .query(PayslipQueries::slip)
                .list();
        record SlipLine(UUID payslipId, PayslipLineView line) {}
        Map<UUID, List<PayslipLineView>> lines = jdbc
                .sql("select * from hr.payslip_line where payroll_id = :payroll order by payslip_id, line_no")
                .param("payroll", payrollId)
                .query((rs, n) -> new SlipLine(rs.getObject("payslip_id", UUID.class), line(rs, n)))
                .list()
                .stream()
                .collect(Collectors.groupingBy(
                        SlipLine::payslipId, Collectors.mapping(SlipLine::line, Collectors.toList())));
        List<Hours> hours = jdbc.sql("""
                        select s.id, d ->> 'dayType' as day_type, sum((d ->> 'nightHours')::numeric) as night,
                               sum((d ->> 'overtimeDayHours')::numeric) as overtime_day,
                               sum((d ->> 'overtimeNightHours')::numeric) as overtime_night
                        from hr.payslip s cross join lateral jsonb_array_elements(s.snapshot -> 'input' -> 'days') d
                        where s.payroll_id = :payroll group by s.id, d ->> 'dayType'
                        """)
                .param("payroll", payrollId)
                .query((rs, n) -> new Hours(
                        rs.getObject("id", UUID.class),
                        rs.getString("day_type"),
                        rs.getBigDecimal("night"),
                        rs.getBigDecimal("overtime_day"),
                        rs.getBigDecimal("overtime_night")))
                .list();
        return new Export(head, slips, lines, hours);
    }

    private PayslipDetailView load(UUID payrollId, UUID payslipId) {
        PayslipView slip = jdbc.sql(SELECT_SLIP + " and s.id = :slip")
                .param("payroll", payrollId)
                .param("slip", payslipId)
                .query(PayslipQueries::slip)
                .optional()
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu lương " + payslipId));
        List<PayslipLineView> lines = jdbc.sql(
                        "select * from hr.payslip_line where payslip_id = :slip order by line_no")
                .param("slip", payslipId)
                .query(PayslipQueries::line)
                .list();
        return new PayslipDetailView(slip, lines);
    }

    private Head head(UUID payrollId) {
        return jdbc.sql("select org_unit_id, pay_month, pay_date, doc_no, status from hr.payroll where id = :id")
                .param("id", payrollId)
                .query((rs, n) -> {
                    LegalEntityInfo company = masterData
                            .legalEntityOf(rs.getObject("org_unit_id", UUID.class))
                            .orElse(null);
                    return new Head(
                            payrollId,
                            company == null ? "" : company.name(),
                            company == null ? null : company.taxCode(),
                            YearMonth.from(rs.getObject("pay_month", LocalDate.class)),
                            rs.getObject("pay_date", LocalDate.class),
                            rs.getString("doc_no"),
                            DocumentStatus.valueOf(rs.getString("status")));
                })
                .optional()
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bảng lương " + payrollId));
    }

    private static PayslipView slip(ResultSet rs, int row) throws SQLException {
        return new PayslipView(
                rs.getObject("id", UUID.class),
                rs.getObject("employee_id", UUID.class),
                rs.getString("employee_code"),
                rs.getString("full_name"),
                rs.getObject("org_unit_id", UUID.class),
                rs.getBigDecimal("worked_days"),
                rs.getBigDecimal("paid_days"),
                rs.getBigDecimal("unpaid_days"),
                rs.getBigDecimal("overtime_hours"),
                rs.getBigDecimal("night_hours"),
                rs.getInt("dependents"),
                rs.getBigDecimal("gross"),
                rs.getBigDecimal("exempt"),
                rs.getBigDecimal("social_base"),
                rs.getBigDecimal("unemployment_base"),
                rs.getBigDecimal("employee_insurance"),
                rs.getBigDecimal("taxable"),
                rs.getBigDecimal("income_tax"),
                rs.getBigDecimal("advance"),
                rs.getBigDecimal("other_deductions"),
                rs.getBigDecimal("net"),
                rs.getBigDecimal("employer_cost"));
    }

    private static PayslipLineView line(ResultSet rs, int row) throws SQLException {
        return new PayslipLineView(
                rs.getString("component_code"),
                rs.getString("name"),
                PayComponentKind.valueOf(rs.getString("kind")),
                rs.getBigDecimal("amount"),
                rs.getBigDecimal("exempt"),
                rs.getString("account_code"),
                rs.getObject("org_unit_id", UUID.class),
                rs.getObject("production_order_id", UUID.class));
    }
}
