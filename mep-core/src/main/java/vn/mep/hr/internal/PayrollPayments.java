package vn.mep.hr.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;

/** Tiền đã chi nhìn từ phía bảng lương (ADR 0059): tạm ứng phải trừ, và bảng lương đã chi thì không đảo được. Không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PayrollPayments {

    private final JdbcClient jdbc;

    PayrollPayments(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Dòng tạm ứng đã chi mà chưa bảng lương nào trừ. */
    public record DueAdvance(UUID lineId, UUID employeeId, BigDecimal amount) {}

    /** Tạm ứng pháp nhân đã chi tới hết ngày {@code to}, chưa trừ, theo nhân viên; xếp ổn định để vào được mã băm. */
    public Map<UUID, List<DueAdvance>> dueAdvances(UUID legalEntityId, LocalDate to, Collection<UUID> employeeIds) {
        Map<UUID, List<DueAdvance>> due = new HashMap<>();
        if (!employeeIds.isEmpty()) {
            jdbc.sql("""
                            select l.id, l.employee_id, l.amount
                            from hr.salary_advance_line l join hr.salary_advance a on a.id = l.salary_advance_id
                            where a.org_unit_id = :unit and a.paid_on <= :to and a.returned_on is null and l.deducted_payroll_id is null
                              and l.employee_id in (:employees)
                            order by l.id
                            """)
                    .param("unit", legalEntityId)
                    .param("to", to)
                    .param("employees", Set.copyOf(employeeIds))
                    .query((rs, n) -> new DueAdvance(
                            rs.getObject("id", UUID.class),
                            rs.getObject("employee_id", UUID.class),
                            rs.getBigDecimal("amount")))
                    .list()
                    .forEach(advance -> due.computeIfAbsent(advance.employeeId(), id -> new ArrayList<>())
                            .add(advance));
        }
        return due;
    }

    /**
     * Đánh dấu các dòng tạm ứng bảng lương vừa duyệt đã trừ.
     *
     * @throws BusinessException {@code PAYROLL_STALE} khi bảng lương khác vừa trừ một dòng trong đó
     */
    public void deduct(UUID payrollId, Collection<UUID> advanceLineIds) {
        if (advanceLineIds.isEmpty()) {
            return;
        }
        // Xếp hàng với việc đảo phiếu chi tạm ứng: đảo xong trước thì dòng không còn để trừ.
        jdbc.sql("""
                        select a.id from hr.salary_advance a
                        where a.id in (select salary_advance_id from hr.salary_advance_line where id in (:lines))
                        order by a.id for share
                        """)
                .param("lines", Set.copyOf(advanceLineIds))
                .query(UUID.class)
                .list();
        int changed = jdbc.sql("""
                        update hr.salary_advance_line set deducted_payroll_id = :payroll
                        where id in (:lines) and deducted_payroll_id is null
                          and salary_advance_id in (select id from hr.salary_advance where returned_on is null)
                        """)
                .param("payroll", payrollId)
                .param("lines", Set.copyOf(advanceLineIds))
                .update();
        if (changed != advanceLineIds.size()) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_STALE,
                    "Bảng lương khác vừa trừ tạm ứng của người ở đây, hoặc phiếu chi tạm ứng vừa bị đảo: tính lại rồi trình.");
        }
    }

    /** Bảng lương bị đảo: tạm ứng nó đã trừ chờ bảng lương khác. */
    public void releaseAdvances(UUID payrollId) {
        jdbc.sql("update hr.salary_advance_line set deducted_payroll_id = null where deducted_payroll_id = :payroll")
                .param("payroll", payrollId)
                .update();
    }

    /**
     * Khóa bảng lương rồi bảo đảm chưa ai trên đó nằm trong đợt chi còn hiệu lực và bảo hiểm, thuế của tháng chưa nộp.
     *
     * @throws BusinessException {@code PAYROLL_PAID}
     */
    public void requireUnpaid(UUID payrollId, UUID legalEntityId, YearMonth month) {
        jdbc.sql("select id from hr.payroll where id = :id for update")
                .param("id", payrollId)
                .query(UUID.class)
                .single();
        boolean inPayout =
                jdbc.sql("""
                        select exists (select 1 from hr.salary_payout_line where payroll_id = :id and status = 'ACTIVE')
                        """).param("id", payrollId).query(Boolean.class).single();
        if (inPayout) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_PAID,
                    "Bảng lương đã có đợt chi: hủy đợt chi chưa trả; đã trả thì đảo phiếu chi, hoặc điều chỉnh ở khoản truy"
                            + " lĩnh, truy thu của tháng sau.");
        }
        boolean contributed = jdbc.sql("""
                        select exists (select 1 from hr.contribution_payment c
                                       where c.org_unit_id = :unit and c.pay_month = :month and c.reverses_payment_id is null
                                         and not exists (select 1 from hr.contribution_payment r
                                                         where r.reverses_payment_id = c.payment_id))
                        """)
                .param("unit", legalEntityId)
                .param("month", month.atDay(1))
                .query(Boolean.class)
                .single();
        if (contributed) {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_PAID,
                    "Bảo hiểm hoặc thuế của tháng đã nộp: đảo phiếu nộp, hoặc điều chỉnh ở khoản truy lĩnh, truy thu của tháng"
                            + " sau.");
        }
    }
}
