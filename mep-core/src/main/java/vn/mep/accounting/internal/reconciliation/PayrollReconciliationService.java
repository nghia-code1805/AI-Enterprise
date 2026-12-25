package vn.mep.accounting.internal.reconciliation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.posting.InventoryPostings;
import vn.mep.accounting.internal.reconciliation.PayrollReconciliation.PayrollReconciliationAccount;
import vn.mep.hr.ContributionAmounts;
import vn.mep.hr.HrApi;
import vn.mep.hr.PayrollBalances;
import vn.mep.platform.kernel.Amounts;

/** Đối chiếu 334, 3335, 338x với số phải trả của {@code hr} (thiết kế GĐ 4 mục 8); tài khoản chi tiết tính vào tài khoản của danh mục. */
@Service
public class PayrollReconciliationService {

    private final HrApi hr;
    private final InventoryPostings postings;
    private final JdbcClient jdbc;

    PayrollReconciliationService(HrApi hr, InventoryPostings postings, JdbcClient jdbc) {
        this.hr = hr;
        this.postings = postings;
        this.jdbc = jdbc;
    }

    private record Ledger(BigDecimal balance, BigDecimal opening) {

        static final Ledger ZERO = new Ledger(BigDecimal.ZERO, BigDecimal.ZERO);
    }

    @PreAuthorize("hasAuthority('accounting.payroll-reconciliation:read')")
    @Transactional(readOnly = true)
    public PayrollReconciliation at(LocalDate date) {
        Map<String, BigDecimal> expected = expected(hr.payrollBalances(date));
        Map<String, Ledger> ledger = new HashMap<>();
        jdbc.sql("""
                        select a.code, coalesce(sum(l.credit - l.debit), 0) as balance,
                            coalesce(sum(l.credit - l.debit) filter (where e.source_type = 'OPENING'), 0) as opening
                        from unnest(:accounts) as a(code)
                        join acc.journal_line l on l.account_code like a.code || '%'
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where e.entry_date <= :date
                        group by a.code
                        """)
                .param("accounts", expected.keySet().toArray(String[]::new))
                .param("date", date)
                .query(rs -> {
                    ledger.put(
                            rs.getString("code"), new Ledger(rs.getBigDecimal("balance"), rs.getBigDecimal("opening")));
                });
        List<PayrollReconciliationAccount> accounts = new ArrayList<>();
        expected.forEach((code, payroll) -> {
            Ledger booked = ledger.getOrDefault(code, Ledger.ZERO);
            accounts.add(new PayrollReconciliationAccount(
                    code,
                    Amounts.vnd(payroll),
                    Amounts.vnd(booked.opening()),
                    Amounts.vnd(booked.balance()),
                    Amounts.vnd(booked.balance().subtract(booked.opening()).subtract(payroll))));
        });
        InventoryPostings.Unposted unposted = postings.unpostedPayroll(date);
        return new PayrollReconciliation(
                date,
                accounts.stream().allMatch(account -> account.difference().signum() == 0),
                unposted.waiting(),
                unposted.errors(),
                unposted.ignored(),
                accounts);
    }

    private static Map<String, BigDecimal> expected(PayrollBalances balances) {
        ContributionAmounts due = balances.contributions();
        Map<String, BigDecimal> expected = new LinkedHashMap<>();
        expected.put("334", balances.wages());
        expected.put("3335", due.incomeTax());
        expected.put("3382", due.unionFee());
        expected.put("3383", due.socialInsurance());
        expected.put("3384", due.healthInsurance());
        expected.put("3386", due.unemploymentInsurance());
        return expected;
    }
}
