package vn.mep.hr.internal.payout;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.ContributionAmounts;
import vn.mep.hr.PayrollBalances;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Số phải nộp bảo hiểm, kinh phí công đoàn, thuế TNCN và số còn phải trả (ADR 0059), tính từ {@code hr.payroll_cost_line} là nguồn của bút toán lương.
 * Không kiểm quyền.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class Contributions {

    /** Số đã nộp, trừ các lần nộp đã đảo: dòng đảo mang số dương và trỏ về lần nộp gốc. */
    private static final String PAID = """
            select coalesce(sum(case when reverses_payment_id is null then social_insurance else -social_insurance end), 0) as si,
                coalesce(sum(case when reverses_payment_id is null then health_insurance else -health_insurance end), 0) as hi,
                coalesce(sum(case when reverses_payment_id is null then unemployment_insurance else -unemployment_insurance end), 0) as ui,
                coalesce(sum(case when reverses_payment_id is null then union_fee else -union_fee end), 0) as union_fee,
                coalesce(sum(case when reverses_payment_id is null then income_tax else -income_tax end), 0) as tax
            from hr.contribution_payment
            """;

    private final JdbcClient jdbc;
    private final PlatformApi platform;
    private final Clock clock;

    Contributions(JdbcClient jdbc, PlatformApi platform, Clock clock) {
        this.jdbc = jdbc;
        this.platform = platform;
        this.clock = clock;
    }

    /** Bảng lương đã ghi sổ, trừ phiếu đảo đã duyệt, trừ số đã nộp. */
    public ContributionAmounts due(UUID legalEntityId, YearMonth month) {
        Map<String, BigDecimal> accrued = new HashMap<>();
        jdbc.sql("""
                        select l.kind, sum(case when p.reversal_of_id is null then l.amount else -l.amount end) as amount
                        from hr.payroll_cost_line l join hr.payroll p on p.id = l.payroll_id
                        where p.org_unit_id = :unit and p.pay_month = :month
                          and (p.status = 'POSTED' or (p.status = 'APPROVED' and p.reversal_of_id is not null))
                        group by l.kind
                        """)
                .param("unit", legalEntityId)
                .param("month", month.atDay(1))
                .query(rs -> {
                    accrued.put(rs.getString("kind"), rs.getBigDecimal("amount"));
                });
        ContributionAmounts paid = jdbc.sql(PAID + "where org_unit_id = :unit and pay_month = :month")
                .param("unit", legalEntityId)
                .param("month", month.atDay(1))
                .query(Contributions::amounts)
                .single();
        return contributions(accrued).minus(paid);
    }

    /** @throws BusinessException {@code CONTRIBUTION_EXCEEDS} */
    public void settle(
            UUID legalEntityId, YearMonth month, ContributionAmounts amounts, UUID paymentId, LocalDate paidOn) {
        lockMonth(legalEntityId, month.atDay(1));
        requireWithin(due(legalEntityId, month), amounts);
        jdbc.sql("""
                        insert into hr.contribution_payment (id, tenant_id, org_unit_id, pay_month, social_insurance,
                            health_insurance, unemployment_insurance, union_fee, income_tax, payment_id, paid_on,
                            version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :unit, :month, :si, :hi, :ui, :union, :tax, :payment, :paidOn,
                            0, :now, :actor, :now, :actor)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("unit", legalEntityId)
                .param("month", month.atDay(1))
                .param("si", amounts.socialInsurance())
                .param("hi", amounts.healthInsurance())
                .param("ui", amounts.unemploymentInsurance())
                .param("union", amounts.unionFee())
                .param("tax", amounts.incomeTax())
                .param("payment", paymentId)
                .param("paidOn", paidOn)
                .param("now", Timestamp.from(clock.instant()))
                .param("actor", CurrentUser.require().userId())
                .update();
        platform.notifyChange("hr.contribution_payment", paymentId);
    }

    /** Khóa các bảng lương của tháng: hai phiếu nộp, việc đảo phiếu nộp và việc đảo bảng lương xếp hàng ở đây. */
    private void lockMonth(UUID legalEntityId, LocalDate month) {
        jdbc.sql("""
                        select id from hr.payroll where org_unit_id = :unit and pay_month = :month
                        order by id for update
                        """)
                .param("unit", legalEntityId)
                .param("month", month)
                .query(UUID.class)
                .list();
    }

    private record PaidMonth(UUID legalEntityId, LocalDate month) {}

    /** Khóa tháng lương mà phiếu chi {@code paymentId} đã nộp bảo hiểm hoặc thuế. */
    void lockMonthOf(UUID paymentId) {
        PaidMonth paid = jdbc.sql("""
                        select org_unit_id, pay_month from hr.contribution_payment
                        where payment_id = :payment and reverses_payment_id is null
                        """)
                .param("payment", paymentId)
                .query((rs, n) -> new PaidMonth(
                        rs.getObject("org_unit_id", UUID.class), rs.getObject("pay_month", LocalDate.class)))
                .optional()
                .orElseThrow(() -> new IllegalStateException("Phiếu chi " + paymentId + " chưa trả khoản nào của hr."));
        lockMonth(paid.legalEntityId(), paid.month());
    }

    /** Lần nộp bằng {@code paymentId} bị đảo ở ngày {@code on}: số còn phải nộp tăng lại đúng bằng số đã nộp. */
    void reverse(UUID paymentId, UUID reversalId, LocalDate on) {
        jdbc.sql("""
                        insert into hr.contribution_payment (id, tenant_id, org_unit_id, pay_month, social_insurance,
                            health_insurance, unemployment_insurance, union_fee, income_tax, payment_id,
                            reverses_payment_id, paid_on, version, created_at, created_by, updated_at, updated_by)
                        select :id, tenant_id, org_unit_id, pay_month, social_insurance, health_insurance,
                            unemployment_insurance, union_fee, income_tax, :reversal, payment_id, :on, 0, :now, :actor,
                            :now, :actor
                        from hr.contribution_payment where payment_id = :payment and reverses_payment_id is null
                        """)
                .param("id", Ids.newId())
                .param("reversal", reversalId)
                .param("on", on)
                .param("now", Timestamp.from(clock.instant()))
                .param("actor", CurrentUser.require().userId())
                .param("payment", paymentId)
                .update();
        platform.notifyChange("hr.contribution_payment", reversalId);
    }

    private static void requireWithin(ContributionAmounts due, ContributionAmounts amounts) {
        if (due.minus(amounts).hasNegative()) {
            throw new BusinessException(
                    HrErrorCode.CONTRIBUTION_EXCEEDS,
                    "Số nộp vượt số còn phải nộp của các bảng lương đã ghi sổ trong tháng.");
        }
    }

    /**
     * Số còn phải trả ở cuối ngày: mọi bảng lương và phiếu đảo đã duyệt có ngày không sau {@code date}, trừ tạm ứng, đợt chi và khoản nộp tới ngày
     * đó. Tiền ngân hàng trả lại thì phải trả tiếp.
     */
    public PayrollBalances balances(LocalDate date) {
        Map<String, BigDecimal> accrued = new HashMap<>();
        jdbc.sql("""
                        select l.kind, sum(case when p.reversal_of_id is null then l.amount else -l.amount end) as amount
                        from hr.payroll_cost_line l join hr.payroll p on p.id = l.payroll_id
                        where p.doc_date <= :date and p.status in ('APPROVED', 'POSTED')
                        group by l.kind
                        """).param("date", date).query(rs -> {
            accrued.put(rs.getString("kind"), rs.getBigDecimal("amount"));
        });
        BigDecimal all = accrued.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal wages = amount(accrued, "WAGE");
        BigDecimal employer = amount(accrued, "EMPLOYER_COST");
        // Phần trừ vào lương là mọi khoản phải trả khác, bỏ phần doanh nghiệp chịu.
        BigDecimal withheld = all.subtract(wages).subtract(employer).subtract(employer);
        BigDecimal paid =
                jdbc.sql("""
                        select coalesce((select sum(l.amount) from hr.salary_payout_line l
                                         join hr.salary_payout p on p.id = l.salary_payout_id
                                         where p.paid_on <= :date
                                           and (l.returned_on is null or l.returned_on > :date)), 0)
                             + coalesce((select sum(l.amount) from hr.salary_advance_line l
                                         join hr.salary_advance a on a.id = l.salary_advance_id
                                         where a.paid_on <= :date
                                           and (a.returned_on is null or a.returned_on > :date)), 0)
                        """).param("date", date).query(BigDecimal.class).single();
        ContributionAmounts contributed = jdbc.sql(PAID + "where paid_on <= :date")
                .param("date", date)
                .query(Contributions::amounts)
                .single();
        return new PayrollBalances(
                wages.subtract(withheld).subtract(paid), contributions(accrued).minus(contributed));
    }

    private static ContributionAmounts contributions(Map<String, BigDecimal> byKind) {
        return new ContributionAmounts(
                amount(byKind, "SOCIAL_INSURANCE"),
                amount(byKind, "HEALTH_INSURANCE"),
                amount(byKind, "UNEMPLOYMENT_INSURANCE"),
                amount(byKind, "UNION_FEE"),
                amount(byKind, "INCOME_TAX"));
    }

    private static BigDecimal amount(Map<String, BigDecimal> byKind, String kind) {
        return byKind.getOrDefault(kind, BigDecimal.ZERO);
    }

    private static ContributionAmounts amounts(ResultSet rs, int row) throws SQLException {
        return new ContributionAmounts(
                rs.getBigDecimal("si"),
                rs.getBigDecimal("hi"),
                rs.getBigDecimal("ui"),
                rs.getBigDecimal("union_fee"),
                rs.getBigDecimal("tax"));
    }
}
