package vn.mep.hr.internal;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;

/**
 * Tháng lương nhìn từ phía nguồn số liệu: ghi sổ bảng công, phiếu báo công đoạn và duyệt bảng lương của cùng một tháng xếp hàng nhau, để không có ngày
 * công hay tiền khoán nào lọt vào sau lần so cuối của bảng lương (ADR 0058). Không kiểm quyền.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PayrollMonths {

    private final HrLocks locks;
    private final JdbcClient jdbc;

    PayrollMonths(HrLocks locks, JdbcClient jdbc) {
        this.locks = locks;
        this.jdbc = jdbc;
    }

    /** Gọi trước lần so số liệu nguồn của lần duyệt bảng lương. */
    public void lockForApproval(YearMonth month) {
        locks.lock(resource(month));
    }

    /**
     * Khóa tháng ở chế độ chia sẻ rồi bảo đảm chưa ai trong {@code employeeIds} có bảng lương đã duyệt của tháng: đổi ngày công hay tiền khoán
     * của họ lúc này thì không bảng lương nào tính lại.
     *
     * @throws BusinessException {@code PAYROLL_CLOSED}
     */
    public void requireOpen(YearMonth month, Collection<UUID> employeeIds) {
        locks.lockShared(resource(month));
        if (employeeIds.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        select p.doc_no from hr.payroll p
                        where p.pay_month = :month and p.status in ('APPROVED', 'POSTED') and p.reversal_of_id is null
                          and exists (select 1 from hr.payslip s
                                      where s.payroll_id = p.id and s.employee_id in (:employees))
                          and not exists (select 1 from hr.payroll r where r.reversal_of_id = p.id and r.status = 'POSTED')
                        order by p.doc_no limit 1
                        """)
                .param("month", month.atDay(1))
                .param("employees", Set.copyOf(employeeIds))
                .query(String.class)
                .optional()
                .ifPresent(docNo -> {
                    throw new BusinessException(
                            HrErrorCode.PAYROLL_CLOSED,
                            "Bảng lương " + docNo + " của tháng đã duyệt và có người trên chứng từ này: "
                                    + "điều chỉnh ở khoản truy lĩnh, truy thu của tháng sau.");
                });
    }

    /** Khóa chia sẻ mọi tháng lương có thể trả trong {@code year}: lần duyệt bảng lương của các tháng đó xếp hàng. */
    public void lockYear(int year) {
        YearMonth last = YearMonth.of(year, 12);
        for (YearMonth month = YearMonth.of(year - 1, 12); !month.isAfter(last); month = month.plusMonths(1)) {
            locks.lockShared(resource(month));
        }
    }

    /** Những người có bảng lương đã duyệt, chưa đảo, của một tháng trong {@code year} hoặc trả trong {@code year}. */
    public Set<UUID> approvedInYear(int year, Collection<UUID> employeeIds) {
        if (employeeIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("""
                        select distinct s.employee_id
                        from hr.payslip s join hr.payroll p on p.id = s.payroll_id
                        where s.employee_id in (:employees)
                          and p.status in ('APPROVED', 'POSTED') and p.reversal_of_id is null
                          and (p.pay_month between :from and :to or p.pay_date between :from and :to)
                          and not exists (select 1 from hr.payroll r where r.reversal_of_id = p.id and r.status = 'POSTED')
                        """)
                .param("employees", Set.copyOf(employeeIds))
                .param("from", LocalDate.of(year, 1, 1))
                .param("to", LocalDate.of(year, 12, 31))
                .query(UUID.class)
                .list());
    }

    /** Số bảng lương và phiếu đảo có ngày trong khoảng mà chưa duyệt đủ cấp. */
    public long unapproved(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        select count(*) from hr.payroll
                        where doc_date between :from and :to and status in ('DRAFT', 'PENDING_APPROVAL')
                        """)
                .param("from", from)
                .param("to", to)
                .query(Long.class)
                .single();
    }

    /** Pháp nhân có hợp đồng hiệu lực trong tháng mà chưa có bảng lương còn hiệu lực. */
    public List<UUID> unitsWithoutPayroll(YearMonth month) {
        return jdbc.sql("""
                        select distinct c.org_unit_id
                        from hr.contract c join hr.employee e on e.id = c.employee_id
                        where c.status = 'APPROVED' and c.effective_from <= :end
                          and coalesce(least(c.end_date, e.leave_date), :end) >= :start
                          and not exists (select 1 from hr.contract later
                                          where later.employee_id = c.employee_id and later.status = 'APPROVED'
                                            and later.effective_from > c.effective_from and later.effective_from <= :start)
                          and not exists (select 1 from hr.payroll p
                                          where p.org_unit_id = c.org_unit_id and p.pay_month = :start
                                            and p.reversal_of_id is null
                                            and not exists (select 1 from hr.payroll r
                                                            where r.reversal_of_id = p.id and r.status = 'POSTED'))
                        order by c.org_unit_id
                        """)
                .param("start", month.atDay(1))
                .param("end", month.atEndOfMonth())
                .query(UUID.class)
                .list();
    }

    private static String resource(YearMonth month) {
        return "hr.payroll:" + month;
    }
}
