package vn.mep.hr.internal.payout;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Tài khoản nhận lương đang dùng của nhiều người. Không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PayeeAccounts {

    private final JdbcClient jdbc;

    PayeeAccounts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record PayeeAccount(
            UUID id, UUID employeeId, String bankName, String accountNo, String accountHolder, Instant changedAt) {}

    /** Theo nhân viên; ai không có tài khoản đang dùng thì không có trong kết quả. */
    Map<UUID, PayeeAccount> inUse(Collection<UUID> employeeIds) {
        if (employeeIds.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql("""
                        select id, employee_id, bank_name, account_no, account_holder, details_changed_at
                        from hr.employee_bank_account where employee_id in (:employees) and status = 'ACTIVE'
                        """)
                .param("employees", Set.copyOf(employeeIds))
                .query((rs, n) -> new PayeeAccount(
                        rs.getObject("id", UUID.class),
                        rs.getObject("employee_id", UUID.class),
                        rs.getString("bank_name"),
                        rs.getString("account_no"),
                        rs.getString("account_holder"),
                        rs.getTimestamp("details_changed_at").toInstant()))
                .list()
                .stream()
                .collect(Collectors.toMap(PayeeAccount::employeeId, account -> account));
    }
}
