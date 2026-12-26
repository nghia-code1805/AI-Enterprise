package vn.mep.hr.internal.payout;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.PayMethod;
import vn.mep.hr.PayableKind;
import vn.mep.hr.SalaryPayable;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;

/**
 * Đợt chi và tạm ứng nhìn từ phía phiếu chi (ADR 0059): giữ chỗ, kiểm tài khoản nhận, ghi đã trả, nhả. Ghi bằng JDBC để việc của kế toán không
 * thành lần sửa chứng từ tạm ứng. Không kiểm quyền: người gọi đã kiểm quyền của phiếu chi. Thứ tự khóa: bảng lương, rồi đợt chi hoặc tạm ứng, rồi
 * tài khoản nhận.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class SalaryPayables {

    /** Tài khoản đổi trong khoảng này được nêu cho người duyệt phiếu chi. */
    private static final Duration RECENT_CHANGE = Duration.ofDays(7);

    private static final String RECENTLY_CHANGED = """
            (select count(*) from hr.%s l join hr.employee_bank_account a
                on a.employee_id = l.employee_id and a.status = 'ACTIVE'
             where l.%s = p.id and p.method = 'BANK' and a.details_changed_at > :recent) as changed_accounts
            """;

    private static final String PAYOUTS =
            """
            select p.id, r.doc_no, p.org_unit_id, p.method, r.pay_date, p.total, p.headcount, p.payment_id,
                p.status = 'PAID' as paid,
                exists (select 1 from hr.salary_payout o where o.payroll_id = p.payroll_id and o.status = 'PAID'
                        and o.id <> p.id) as partly_paid,
            """ + RECENTLY_CHANGED.formatted("salary_payout_line", "salary_payout_id") + """
            from hr.salary_payout p join hr.payroll r on r.id = p.payroll_id
            where p.status <> 'CANCELLED'
            """;

    private static final String ADVANCES =
            """
            select p.id, p.doc_no, p.org_unit_id, p.method, null::date as pay_date,
                (select sum(l.amount) from hr.salary_advance_line l where l.salary_advance_id = p.id) as total,
                (select count(*) from hr.salary_advance_line l where l.salary_advance_id = p.id) as headcount,
                p.payment_id, p.paid_on is not null as paid, false as partly_paid,
            """ + RECENTLY_CHANGED.formatted("salary_advance_line", "salary_advance_id") + """
            from hr.salary_advance p
            where p.status = 'APPROVED' and p.cancelled_on is null
            """;

    private final JdbcClient jdbc;
    private final PlatformApi platform;
    private final Clock clock;

    SalaryPayables(JdbcClient jdbc, PlatformApi platform, Clock clock) {
        this.jdbc = jdbc;
        this.platform = platform;
        this.clock = clock;
    }

    public Optional<SalaryPayable> find(PayableKind kind, UUID id) {
        return query(kind, "and p.id = :id", id).stream().findFirst();
    }

    /** Khoản chưa phiếu chi nào giữ. */
    public List<SalaryPayable> open() {
        List<SalaryPayable> open = new ArrayList<>();
        for (PayableKind kind : PayableKind.values()) {
            open.addAll(query(kind, "and p.payment_id is null order by 2, p.id", null));
        }
        return open;
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code PAYABLE_NOT_OPEN}, {@code PAYEE_CHANGED} */
    public SalaryPayable claim(PayableKind kind, UUID id, UUID paymentId) {
        lock(kind, id);
        SalaryPayable payable = find(kind, id)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không có đợt chi hoặc tạm ứng đã duyệt " + id));
        UUID holder = payable.paymentId();
        if (payable.paid() || (holder != null && !holder.equals(paymentId))) {
            throw new BusinessException(
                    HrErrorCode.PAYABLE_NOT_OPEN,
                    payable.paid()
                            ? "Khoản của " + payable.reference() + " đã trả."
                            : "Khoản của " + payable.reference() + " đang được một phiếu chi khác giữ.");
        }
        if (holder == null) {
            changeOne(
                    kind,
                    "payment_id = :payment" + (kind == PayableKind.SALARY ? ", status = 'CLAIMED'" : ""),
                    "payment_id is null",
                    id,
                    paymentId,
                    null);
        }
        if (payable.method() == PayMethod.BANK) {
            lockAccounts(kind, id);
            if (kind == PayableKind.SALARY_ADVANCE && holder == null) {
                snapshotAccounts(id);
            }
            requireSameAccounts(kind, id);
        }
        return payable;
    }

    public void settle(PayableKind kind, UUID id, UUID paymentId, LocalDate paidOn) {
        changeOne(
                kind,
                "paid_on = :paidOn" + (kind == PayableKind.SALARY ? ", status = 'PAID'" : ""),
                "payment_id = :payment and paid_on is null",
                id,
                paymentId,
                paidOn);
    }

    public void release(PayableKind kind, UUID id, UUID paymentId) {
        changeOne(
                kind,
                "payment_id = null" + (kind == PayableKind.SALARY ? ", status = 'OPEN'" : ""),
                "payment_id = :payment and paid_on is null",
                id,
                paymentId,
                null);
        if (kind == PayableKind.SALARY_ADVANCE) {
            // Lần trình phiếu chi sau chụp lại tài khoản hiện tại.
            jdbc.sql("""
                            update hr.salary_advance_line set bank_account_id = null, bank_name = null, account_no = null,
                                account_holder = null, account_changed_at = null
                            where salary_advance_id = :id
                            """).param("id", id).update();
        }
    }

    private List<SalaryPayable> query(PayableKind kind, String condition, @Nullable UUID id) {
        JdbcClient.StatementSpec statement = jdbc.sql((kind == PayableKind.SALARY ? PAYOUTS : ADVANCES) + condition)
                .param("recent", Timestamp.from(clock.instant().minus(RECENT_CHANGE)));
        return (id == null ? statement : statement.param("id", id))
                .query((rs, n) -> payable(kind, rs))
                .list();
    }

    private static SalaryPayable payable(PayableKind kind, ResultSet rs) throws SQLException {
        return new SalaryPayable(
                kind,
                rs.getObject("id", UUID.class),
                rs.getString("doc_no"),
                rs.getObject("org_unit_id", UUID.class),
                PayMethod.valueOf(rs.getString("method")),
                rs.getObject("pay_date", LocalDate.class),
                rs.getBigDecimal("total"),
                rs.getInt("headcount"),
                rs.getInt("changed_accounts"),
                rs.getBoolean("partly_paid"),
                rs.getObject("payment_id", UUID.class),
                rs.getBoolean("paid"));
    }

    private void lock(PayableKind kind, UUID id) {
        if (kind == PayableKind.SALARY) {
            jdbc.sql("""
                            select id from hr.payroll
                            where id = (select payroll_id from hr.salary_payout where id = :id) for update
                            """).param("id", id).query(UUID.class).optional();
        }
        jdbc.sql("select id from " + header(kind) + " where id = :id for update")
                .param("id", id)
                .query(UUID.class)
                .optional();
    }

    private void lockAccounts(PayableKind kind, UUID id) {
        jdbc.sql("select a.id from hr.employee_bank_account a where a.status = 'ACTIVE' and a.employee_id in (select "
                        + "employee_id from " + lines(kind) + " where " + parent(kind)
                        + " = :id) order by a.id for share")
                .param("id", id)
                .query(UUID.class)
                .list();
    }

    private void snapshotAccounts(UUID advanceId) {
        jdbc.sql("""
                        update hr.salary_advance_line l set bank_account_id = a.id, bank_name = a.bank_name,
                            account_no = a.account_no, account_holder = a.account_holder,
                            account_changed_at = a.details_changed_at
                        from hr.employee_bank_account a
                        where l.salary_advance_id = :id and a.employee_id = l.employee_id and a.status = 'ACTIVE'
                        """).param("id", advanceId).update();
    }

    private void requireSameAccounts(PayableKind kind, UUID id) {
        long different = jdbc.sql("select count(*) from " + lines(kind) + " l where l." + parent(kind) + " = :id" + """
                         and not exists (select 1 from hr.employee_bank_account a
                                         where a.id = l.bank_account_id and a.status = 'ACTIVE'
                                           and a.bank_name = l.bank_name and a.account_no = l.account_no
                                           and a.account_holder = l.account_holder
                                           and a.details_changed_at = l.account_changed_at)
                        """)
                .param("id", id)
                .query(Long.class)
                .single();
        if (different > 0) {
            throw new BusinessException(
                    HrErrorCode.PAYEE_CHANGED,
                    "Tài khoản nhận lương của " + different + " người đã đổi, thiếu hoặc ngừng dùng. "
                            + (kind == PayableKind.SALARY
                                    ? "Trả phiếu chi về nháp, nhân sự hủy đợt chi rồi lập lại."
                                    : "Trả phiếu chi về nháp, kiểm tài khoản rồi trình lại."));
        }
    }

    /** Sửa đúng một dòng đầu còn thỏa {@code condition}; dòng đã khóa hoặc lỗi lập trình nếu không có dòng nào. */
    private void changeOne(
            PayableKind kind, String set, String condition, UUID id, UUID paymentId, @Nullable LocalDate paidOn) {
        int changed = jdbc.sql("update " + header(kind) + " set " + set
                        + ", version = version + 1, updated_at = :now, updated_by = :actor where id = :id and "
                        + condition)
                .param("payment", paymentId)
                .param("paidOn", paidOn)
                .param("now", Timestamp.from(clock.instant()))
                .param("actor", CurrentUser.require().userId())
                .param("id", id)
                .update();
        if (changed != 1) {
            throw new IllegalStateException("Phiếu chi " + paymentId + " không giữ khoản " + kind + " " + id + ".");
        }
        platform.notifyChange(kind == PayableKind.SALARY ? SalaryPayoutService.TOPIC : SalaryAdvanceService.TOPIC, id);
    }

    private static String header(PayableKind kind) {
        return kind == PayableKind.SALARY ? "hr.salary_payout" : "hr.salary_advance";
    }

    private static String lines(PayableKind kind) {
        return kind == PayableKind.SALARY ? "hr.salary_payout_line" : "hr.salary_advance_line";
    }

    private static String parent(PayableKind kind) {
        return kind == PayableKind.SALARY ? "salary_payout_id" : "salary_advance_id";
    }
}
