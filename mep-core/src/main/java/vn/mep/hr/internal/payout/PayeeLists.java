package vn.mep.hr.internal.payout;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.PayableKind;
import vn.mep.hr.SalaryPayee;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/** Danh sách người nhận tiền đầy đủ số tài khoản, để gửi ngân hàng hoặc ký nhận tiền mặt. */
@Component
public class PayeeLists {

    private final JdbcClient jdbc;

    PayeeLists(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Payee(
            String employeeCode,
            String employeeName,
            @Nullable String bankName,
            @Nullable String accountNo,
            @Nullable String accountHolder,
            BigDecimal amount) {}

    /** Đợt chi: bản chụp lúc lập. Tạm ứng: bản chụp lúc trình phiếu chi, chưa trình thì tài khoản hiện tại. */
    @PreAuthorize("hasAuthority('hr.payroll:export') and hasAuthority('hr.salary:read') "
            + "and hasAuthority('hr.employee-bank-account:read')")
    @Transactional(readOnly = true)
    public List<Payee> of(PayableKind kind, UUID id) {
        String sql = kind == PayableKind.SALARY ? """
                select e.code, e.full_name, l.bank_name, l.account_no, l.account_holder, l.amount
                from hr.salary_payout_line l join hr.employee e on e.id = l.employee_id
                where l.salary_payout_id = :id and l.status <> 'CANCELLED' order by l.line_no
                """ : """
                select e.code, e.full_name, coalesce(l.bank_name, a.bank_name) as bank_name,
                    coalesce(l.account_no, a.account_no) as account_no,
                    coalesce(l.account_holder, a.account_holder) as account_holder, l.amount
                from hr.salary_advance_line l
                join hr.salary_advance d on d.id = l.salary_advance_id
                join hr.employee e on e.id = l.employee_id
                left join hr.employee_bank_account a
                    on a.employee_id = l.employee_id and a.status = 'ACTIVE' and d.method = 'BANK'
                where l.salary_advance_id = :id order by lower(e.code)
                """;
        List<Payee> payees = jdbc.sql(sql)
                .param("id", id)
                .query((rs, n) -> new Payee(
                        rs.getString("code"),
                        rs.getString("full_name"),
                        rs.getString("bank_name"),
                        rs.getString("account_no"),
                        rs.getString("account_holder"),
                        rs.getBigDecimal("amount")))
                .list();
        if (payees.isEmpty()) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không có danh sách người nhận của khoản " + id);
        }
        return payees;
    }

    /** Người nhận chuyển khoản để lập tệp cho ngân hàng, chỉ theo bản chụp; người đã bị trả lại tiền thì đợt chi khác trả. */
    @PreAuthorize("hasAuthority('hr.payroll:export') and hasAuthority('hr.salary:read') "
            + "and hasAuthority('hr.employee-bank-account:read')")
    @Transactional(readOnly = true)
    public List<SalaryPayee> forTransfer(PayableKind kind, UUID id) {
        return jdbc.sql(
                        kind == PayableKind.SALARY
                                ? "select l.bank_name, l.account_no, l.account_holder, l.amount from hr.salary_payout_line l"
                                        + " where l.salary_payout_id = :id and l.status = 'ACTIVE' order by l.line_no"
                                : "select l.bank_name, l.account_no, l.account_holder, l.amount from hr.salary_advance_line l"
                                        + " join hr.employee e on e.id = l.employee_id"
                                        + " where l.salary_advance_id = :id order by lower(e.code)")
                .param("id", id)
                .query((rs, n) -> new SalaryPayee(
                        rs.getString("bank_name"),
                        rs.getString("account_no"),
                        rs.getString("account_holder"),
                        rs.getBigDecimal("amount")))
                .list();
    }
}
