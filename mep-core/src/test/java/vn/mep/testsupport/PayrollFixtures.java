package vn.mep.testsupport;

import java.time.YearMonth;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.Ids;

/** Bảng lương ghi thẳng cho test của xưởng và kế toán, vốn chỉ cần biết tháng đã chốt lương hay chưa (ADR 0058). */
public final class PayrollFixtures {

    private PayrollFixtures() {}

    /**
     * Bảng lương của tháng ở trạng thái {@code status}, mỗi nhân viên một phiếu lương toàn số 0, chờ đủ {@code expectedEntries} bút toán. Gọi trong transaction
     * của tenant.
     */
    public static UUID payroll(
            JdbcClient jdbc,
            UUID tenant,
            UUID orgUnit,
            YearMonth month,
            String status,
            int expectedEntries,
            UUID... employees) {
        UUID id = Ids.newId();
        UUID actor = Ids.newId();
        jdbc.sql("""
                        insert into hr.payroll (id, tenant_id, org_unit_id, doc_date, doc_no, pay_month, pay_date, calc_request_no,
                            expected_entries, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :unit, :end, :no, :start, :end, 0, :entries, 0, now(), :actor, now(), :actor)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("unit", orgUnit)
                .param("start", month.atDay(1))
                .param("end", month.atEndOfMonth())
                .param("no", "BL-" + id.toString().substring(24))
                .param("entries", expectedEntries)
                .param("actor", actor)
                .update();
        for (UUID employee : employees) {
            jdbc.sql("""
                            insert into hr.payslip (id, tenant_id, payroll_id, employee_id, org_unit_id, worked_days, paid_days,
                                unpaid_days, overtime_hours, night_hours, dependents, gross, exempt, social_base, unemployment_base,
                                employee_insurance, taxable, income_tax, advance, other_deductions, net, employer_cost, snapshot,
                                version, created_at, created_by, updated_at, updated_by)
                            values (:id, :tenant, :payroll, :employee, :unit, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, '{}',
                                0, now(), :actor, now(), :actor)
                            """)
                    .param("id", Ids.newId())
                    .param("tenant", tenant)
                    .param("payroll", id)
                    .param("employee", employee)
                    .param("unit", orgUnit)
                    .param("actor", actor)
                    .update();
        }
        jdbc.sql("update hr.payroll set status = :status where id = :id")
                .param("status", status)
                .param("id", id)
                .update();
        return id;
    }

    /** Quỹ đang dùng, ghi thẳng. Gọi trong transaction của tenant. */
    public static UUID cashAccount(JdbcClient jdbc, UUID tenant, UUID orgUnit, String kind, String ledgerAccount) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        insert into fin.cash_account (id, tenant_id, code, name, kind, ledger_account_code, org_unit_id, status,
                            version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :kind, 'Quỹ ' || :kind, :kind, :ledger, :unit, 'ACTIVE', 0, now(), :id, now(), :id)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("kind", kind)
                .param("ledger", ledgerAccount)
                .param("unit", orgUnit)
                .update();
        return id;
    }

    /** Tài khoản nhận lương đang dùng, đổi lần cuối từ lâu. Gọi trong transaction của tenant. */
    public static UUID bankAccount(JdbcClient jdbc, UUID tenant, UUID employee, String accountNo) {
        UUID id = Ids.newId();
        jdbc.sql("""
                        insert into hr.employee_bank_account (id, tenant_id, employee_id, bank_name, account_no, account_holder,
                            status, details_changed_at, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :employee, 'Vietcombank', :no, 'NGUOI LAO DONG', 'ACTIVE', '2020-01-01', 0, now(),
                            :id, now(), :id)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("employee", employee)
                .param("no", accountNo)
                .update();
        return id;
    }
}
