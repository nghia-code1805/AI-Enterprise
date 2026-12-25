package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.paycomponent.SystemPayComponent;
import vn.mep.hr.internal.payroll.PayrollSources.Member;
import vn.mep.hr.internal.payroll.PayrollSources.Source;
import vn.mep.hr.internal.payroll.PayslipResult.Issue;
import vn.mep.hr.internal.payroll.PayslipResult.Severity;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Tính một bảng lương ở core-worker: đọc nguồn, tính từng người, thay cả bộ phiếu lương, ghi số tổng, trong một transaction (ADR 0058). Khóa đầu
 * bảng lương trước; bảng không còn nháp, đã xóa hoặc đã có yêu cầu mới hơn thì bỏ qua. Vấn đề của từng người ghi vào {@code hr.payroll_issue}; ngoại lệ
 * ra khỏi đây chỉ là lỗi kỹ thuật và outbox thử lại từ đầu.
 */
@Service
class PayrollRunner {

    /** Con trước, cha sau. */
    static final List<String> RESULT_TABLES = List.of("payroll_issue", "payroll_cost_line", "payslip_line", "payslip");

    private final PayrollRepository payrolls;
    private final PayrollSources sources;
    private final PayrollCostLines costLines;
    private final NamedParameterJdbcTemplate jdbc;
    private final PlatformApi platform;
    private final Clock clock;

    PayrollRunner(
            PayrollRepository payrolls,
            PayrollSources sources,
            PayrollCostLines costLines,
            NamedParameterJdbcTemplate jdbc,
            PlatformApi platform,
            Clock clock) {
        this.payrolls = payrolls;
        this.sources = sources;
        this.costLines = costLines;
        this.jdbc = jdbc;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('hr.payroll:update')")
    @Transactional
    void run(UUID payrollId, int requestNo) {
        Payroll payroll = payrolls.findForUpdate(payrollId).orElse(null);
        if (payroll == null
                || payroll.getStatus() != DocumentStatus.DRAFT
                || payroll.getCalcRequestNo() != requestNo
                || payroll.getCalcStatus() != Payroll.CalcStatus.REQUESTED) {
            return;
        }
        Source source = sources.read(payroll);
        Map<String, String> names = new HashMap<>();
        source.setup().rules().forEach(rule -> names.put(rule.code(), rule.name()));
        for (SystemPayComponent component : SystemPayComponent.values()) {
            names.put(component.name(), component.displayName());
        }
        List<Map<String, @Nullable Object>> slips = new ArrayList<>();
        List<Map<String, @Nullable Object>> lines = new ArrayList<>();
        List<Map<String, @Nullable Object>> issues = new ArrayList<>();
        List<PayslipResult.Totals> totals = new ArrayList<>();
        List<PayrollCosts.Slip> costs = new ArrayList<>();
        for (Member member : source.members()) {
            PayslipResult result = PayrollCalculator.calculate(source.setup(), member.person());
            UUID slipId = Ids.newId();
            slips.add(slip(payroll, slipId, member, result));
            for (int i = 0; i < result.lines().size(); i++) {
                lines.add(line(payroll, slipId, i + 1, result.lines().get(i), names));
            }
            List<Issue> all = new ArrayList<>(member.issues());
            all.addAll(result.issues());
            for (Issue issue : all) {
                Map<String, @Nullable Object> row = row(payroll, Ids.newId());
                row.put("line_no", issues.size() + 1);
                row.put("employee_id", member.employeeId());
                row.put("severity", issue.severity().name());
                row.put("message", issue.message());
                issues.add(row);
            }
            totals.add(result.totals());
            costs.add(new PayrollCosts.Slip(member.orgUnitId(), member.costGroup(), result.lines()));
        }
        for (String table : RESULT_TABLES) {
            jdbc.update("delete from hr." + table + " where payroll_id = :payroll", Map.of("payroll", payrollId));
        }
        insert("payslip", slips);
        insert("payslip_line", lines);
        insert("payroll_issue", issues);
        costLines.insert(payroll, PayrollCosts.of(costs));
        writeTotals(payroll, source, totals, errors(issues));
        platform.notifyChange(PayrollService.TOPIC, payrollId);
    }

    private static int errors(List<Map<String, @Nullable Object>> issues) {
        return (int) issues.stream()
                .filter(row -> Severity.ERROR.name().equals(row.get("severity")))
                .count();
    }

    private void writeTotals(Payroll payroll, Source source, List<PayslipResult.Totals> totals, int errors) {
        Map<String, @Nullable Object> values = new HashMap<>();
        values.put("id", payroll.requireId());
        values.put("no", payroll.getCalcRequestNo());
        values.put("now", Timestamp.from(clock.instant()));
        values.put("hash", source.hash());
        values.put("setup", source.setupSnapshot());
        values.put("headcount", totals.size());
        values.put("errors", errors);
        values.put("gross", sum(totals, PayslipResult.Totals::gross));
        values.put("insurance", sum(totals, PayslipResult.Totals::employeeInsurance));
        values.put("tax", sum(totals, PayslipResult.Totals::tax));
        values.put("other", sum(totals, PayslipResult.Totals::otherDeductions));
        values.put("net", sum(totals, PayslipResult.Totals::net));
        values.put("employer", sum(totals, PayslipResult.Totals::employerCost));
        jdbc.update("""
                update hr.payroll set calculated_no = :no, calculated_at = :now, source_hash = :hash,
                    setup_snapshot = cast(:setup as jsonb), headcount = :headcount, error_count = :errors, gross = :gross,
                    employee_insurance = :insurance, income_tax = :tax, other_deductions = :other, net = :net,
                    employer_cost = :employer, version = version + 1
                where id = :id
                """, values);
    }

    private static BigDecimal sum(
            List<PayslipResult.Totals> totals, Function<PayslipResult.Totals, BigDecimal> amount) {
        return totals.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Map<String, @Nullable Object> slip(Payroll payroll, UUID id, Member member, PayslipResult result) {
        PayslipResult.Days days = result.days();
        PayslipResult.Totals totals = result.totals();
        Map<String, @Nullable Object> row = row(payroll, id);
        row.put("employee_id", member.employeeId());
        row.put("org_unit_id", member.orgUnitId());
        row.put(
                "cost_group",
                member.costGroup() == null ? null : member.costGroup().name());
        row.put("worked_days", days.worked());
        row.put("paid_days", days.paid());
        row.put("unpaid_days", days.unpaid());
        row.put("overtime_hours", days.overtimeHours());
        row.put("night_hours", days.nightHours());
        row.put("dependents", member.person().dependents());
        row.put("gross", totals.gross());
        row.put("exempt", totals.exempt());
        row.put("social_base", totals.socialBase());
        row.put("unemployment_base", totals.unemploymentBase());
        row.put("employee_insurance", totals.employeeInsurance());
        row.put("taxable", totals.taxable());
        row.put("income_tax", totals.tax());
        row.put("advance", totals.advance());
        row.put("other_deductions", totals.otherDeductions());
        row.put("net", totals.net());
        row.put("employer_cost", totals.employerCost());
        row.put("snapshot", member.snapshot());
        return row;
    }

    private Map<String, @Nullable Object> line(
            Payroll payroll, UUID slipId, int lineNo, PayslipResult.Line line, Map<String, String> names) {
        Map<String, @Nullable Object> row = row(payroll, Ids.newId());
        row.put("payslip_id", slipId);
        row.put("line_no", lineNo);
        row.put("component_code", line.code());
        row.put("name", names.getOrDefault(line.code(), line.code()));
        row.put("kind", line.kind().name());
        row.put("amount", line.amount());
        row.put("exempt", line.exempt());
        row.put("account_code", line.accountCode());
        row.put("org_unit_id", line.orgUnitId());
        row.put("production_order_id", line.productionOrderId());
        return row;
    }

    /** Cột chung; người ghi trên dòng kết quả là người lập bảng lương, vì ở worker không có người dùng đăng nhập. */
    private Map<String, @Nullable Object> row(Payroll payroll, UUID id) {
        Timestamp now = Timestamp.from(clock.instant());
        UUID actor = Objects.requireNonNull(payroll.getCreatedBy(), "createdBy");
        Map<String, @Nullable Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("tenant_id", TenantContext.requireTenantId());
        row.put("payroll_id", payroll.requireId());
        row.put("version", 0L);
        row.put("created_at", now);
        row.put("created_by", actor);
        row.put("updated_at", now);
        row.put("updated_by", actor);
        return row;
    }

    /** Chèn theo lô; mọi dòng có cùng bộ cột, tên cột là hằng số trong lớp này. */
    @SuppressWarnings("unchecked")
    private void insert(String table, List<Map<String, @Nullable Object>> rows) {
        if (rows.isEmpty()) {
            return;
        }
        List<String> columns = List.copyOf(rows.getFirst().keySet());
        String values = columns.stream()
                .map(column -> "snapshot".equals(column) ? "cast(:snapshot as jsonb)" : ":" + column)
                .collect(Collectors.joining(", "));
        jdbc.batchUpdate(
                "insert into hr." + table + " (" + String.join(", ", columns) + ") values (" + values + ")",
                rows.toArray(Map[]::new));
    }
}
