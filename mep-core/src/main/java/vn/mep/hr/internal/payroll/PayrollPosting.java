package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.events.PayrollApproved;
import vn.mep.hr.events.PayrollContributionsAccrued;
import vn.mep.hr.events.PayrollCostLine;
import vn.mep.hr.internal.payroll.PayrollCosts.CostLine;
import vn.mep.hr.internal.payroll.PayrollCosts.Kind;
import vn.mep.platform.PlatformApi;

/**
 * Đưa bảng lương đã duyệt sang bộ hạch toán (thiết kế GĐ 4 mục 7.3): hai sự kiện, hai bút toán. Bảng lương nhớ số bút toán phải chờ để
 * {@link PayrollPostingTarget} chỉ đặt "Đã ghi sổ" khi đủ.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PayrollPosting {

    private final PayrollCostLines costLines;
    private final PlatformApi platform;
    private final JdbcClient jdbc;

    PayrollPosting(PayrollCostLines costLines, PlatformApi platform, JdbcClient jdbc) {
        this.costLines = costLines;
        this.platform = platform;
        this.jdbc = jdbc;
    }

    /** Phát sự kiện của bảng lương (hoặc phiếu đảo) vừa duyệt đủ cấp, đã ghi xuống database. Trả {@code false} khi không có số nào để ghi. */
    boolean publish(Payroll payroll) {
        List<CostLine> lines = costLines.of(payroll.requireId());
        boolean wages = lines.stream().anyMatch(line -> line.kind() == Kind.WAGE);
        boolean contributions = lines.stream().anyMatch(line -> line.kind() != Kind.WAGE);
        int entries = (wages ? 1 : 0) + (contributions ? 1 : 0);
        jdbc.sql("update hr.payroll set expected_entries = :entries where id = :id")
                .param("entries", entries)
                .param("id", payroll.requireId())
                .update();
        boolean reversal = payroll.isReversal();
        if (wages) {
            publish(
                    reversal ? PayrollApproved.EVENT_TYPE_REVERSAL : PayrollApproved.EVENT_TYPE,
                    payroll,
                    wages(payroll, lines));
        }
        if (contributions) {
            publish(
                    reversal ? PayrollContributionsAccrued.EVENT_TYPE_REVERSAL : PayrollContributionsAccrued.EVENT_TYPE,
                    payroll,
                    contributions(payroll, lines));
        }
        return entries > 0;
    }

    /** Kết quả tính có dòng chi phí để hạch toán. */
    boolean hasCosts(Payroll payroll) {
        return !costLines.of(payroll.requireId()).isEmpty();
    }

    /** Chép số tổng và dòng chi phí của bảng lương gốc sang phiếu đảo; phiếu lương từng người chỉ có ở bản gốc. */
    void copyToReversal(Payroll original, Payroll reversal) {
        jdbc.sql("""
                        update hr.payroll r set headcount = o.headcount, gross = o.gross, employee_insurance = o.employee_insurance,
                            income_tax = o.income_tax, other_deductions = o.other_deductions, net = o.net,
                            employer_cost = o.employer_cost
                        from hr.payroll o where r.id = :reversal and o.id = :original
                        """)
                .param("reversal", reversal.requireId())
                .param("original", original.requireId())
                .update();
        costLines.insert(reversal, costLines.of(original.requireId()));
    }

    private void publish(String eventType, Payroll payroll, Object event) {
        platform.publish(eventType, PayrollService.TOPIC, payroll.requireId(), event);
    }

    private static PayrollApproved wages(Payroll payroll, List<CostLine> all) {
        List<CostLine> lines =
                all.stream().filter(line -> line.kind() == Kind.WAGE).toList();
        Predicate<CostLine> ofOrder = line -> line.productionOrderId() != null;
        Predicate<CostLine> negative = line -> line.amount().signum() < 0;
        return new PayrollApproved(
                PayrollApproved.DOCUMENT_TYPE,
                payroll.requireId(),
                docNo(payroll),
                payroll.getDocDate(),
                payroll.getOrgUnitId(),
                select(lines, ofOrder.negate().and(negative.negate())),
                select(lines, ofOrder.and(negative.negate())),
                select(lines, ofOrder.negate().and(negative)),
                select(lines, ofOrder.and(negative)),
                sum(lines));
    }

    private static PayrollContributionsAccrued contributions(Payroll payroll, List<CostLine> all) {
        BigDecimal employer = sum(all, Kind.EMPLOYER_COST);
        BigDecimal payable = sum(all).subtract(sum(all, Kind.WAGE)).subtract(employer);
        return new PayrollContributionsAccrued(
                PayrollApproved.DOCUMENT_TYPE,
                payroll.requireId(),
                docNo(payroll),
                payroll.getDocDate(),
                payroll.getOrgUnitId(),
                select(all, line -> line.kind() == Kind.EMPLOYER_COST),
                sum(all, Kind.SOCIAL_INSURANCE),
                sum(all, Kind.HEALTH_INSURANCE),
                sum(all, Kind.UNEMPLOYMENT_INSURANCE),
                sum(all, Kind.UNION_FEE),
                sum(all, Kind.INCOME_TAX),
                select(all, line -> line.kind() == Kind.OTHER_PAYABLE),
                payable.subtract(employer));
    }

    private static String docNo(Payroll payroll) {
        return Objects.requireNonNull(payroll.getDocNo(), "docNo");
    }

    private static List<PayrollCostLine> select(List<CostLine> lines, Predicate<CostLine> filter) {
        return lines.stream()
                .filter(filter)
                .map(line -> new PayrollCostLine(
                        Objects.requireNonNull(line.accountCode(), "accountCode"),
                        line.orgUnitId(),
                        line.productionOrderId(),
                        line.amount().abs()))
                .toList();
    }

    private static BigDecimal sum(List<CostLine> lines, Kind kind) {
        return sum(lines.stream().filter(line -> line.kind() == kind).toList());
    }

    private static BigDecimal sum(List<CostLine> lines) {
        return lines.stream().map(CostLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
