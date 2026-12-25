package vn.mep.hr.internal;

import java.time.YearMonth;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;

/**
 * Tháng lương nhìn từ phía nguồn số liệu: ghi sổ bảng công và duyệt bảng lương của cùng một tháng xếp hàng nhau, để không có ngày công nào lọt vào sau
 * lần so cuối của bảng lương (ADR 0058). Không kiểm quyền.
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
     * Khóa tháng ở chế độ chia sẻ rồi bảo đảm chưa ai trong {@code employeeIds} có bảng lương đã duyệt của tháng: đổi ngày công của họ lúc này thì
     * không bảng lương nào tính lại.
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
                            "Bảng lương " + docNo + " của tháng đã duyệt và có người trên bảng công này: "
                                    + "điều chỉnh ở khoản truy lĩnh, truy thu của tháng sau.");
                });
    }

    private static String resource(YearMonth month) {
        return "hr.payroll:" + month;
    }
}
