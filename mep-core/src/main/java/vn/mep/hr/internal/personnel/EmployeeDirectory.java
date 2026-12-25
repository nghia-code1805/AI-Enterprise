package vn.mep.hr.internal.personnel;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.ContributionAmounts;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.hr.PayableKind;
import vn.mep.hr.PayrollBalances;
import vn.mep.hr.SalaryPayable;
import vn.mep.hr.SalaryPayee;
import vn.mep.hr.internal.PayrollMonths;
import vn.mep.hr.internal.payout.Contributions;
import vn.mep.hr.internal.payout.PayeeLists;
import vn.mep.hr.internal.payout.SalaryPayables;

/** Cài {@link HrApi} dưới RLS của tenant hiện tại: đọc nhân viên ở đây, phần bảng lương và chi lương ủy quyền cho {@link PayrollMonths}, {@link SalaryPayables}, {@link Contributions}. */
@Component
class EmployeeDirectory implements HrApi {

    private final JdbcClient jdbc;
    private final PayrollMonths months;
    private final SalaryPayables payables;
    private final Contributions contributions;
    private final PayeeLists payees;

    EmployeeDirectory(
            JdbcClient jdbc,
            PayrollMonths months,
            SalaryPayables payables,
            Contributions contributions,
            PayeeLists payees) {
        this.jdbc = jdbc;
        this.months = months;
        this.payables = payables;
        this.contributions = contributions;
        this.payees = payees;
    }

    @Transactional
    @Override
    public Optional<EmployeeInfo> employee(UUID employeeId) {
        return jdbc.sql("select id, code, full_name, org_unit_id, status from hr.employee where id = :id for share")
                .param("id", employeeId)
                .query((rs, n) -> new EmployeeInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("full_name"),
                        rs.getObject("org_unit_id", UUID.class),
                        EmployeeStatus.ACTIVE.name().equals(rs.getString("status"))))
                .optional();
    }

    @Transactional
    @Override
    public Optional<UUID> employeeIdByCode(String code) {
        return jdbc.sql("select id from hr.employee where lower(code) = lower(:code)")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public void requirePieceworkOpen(LocalDate date, Collection<UUID> employeeIds) {
        months.requireOpen(YearMonth.from(date), employeeIds);
    }

    @Transactional(readOnly = true)
    @Override
    public long unapprovedPayrolls(LocalDate from, LocalDate to) {
        return months.unapproved(from, to);
    }

    @Transactional(readOnly = true)
    @Override
    public List<UUID> unitsWithoutPayroll(YearMonth month) {
        return months.unitsWithoutPayroll(month);
    }

    @Transactional(readOnly = true)
    @Override
    public Optional<SalaryPayable> salaryPayable(PayableKind kind, UUID id) {
        return payables.find(kind, id);
    }

    @Transactional(readOnly = true)
    @Override
    public List<SalaryPayable> openPayables() {
        return payables.open();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public SalaryPayable claimPayable(PayableKind kind, UUID id, UUID paymentId) {
        return payables.claim(kind, id, paymentId);
    }

    @Transactional(readOnly = true)
    @Override
    public List<SalaryPayee> salaryPayees(PayableKind kind, UUID id) {
        return payees.forTransfer(kind, id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public void settlePayable(PayableKind kind, UUID id, UUID paymentId, LocalDate paidOn) {
        payables.settle(kind, id, paymentId, paidOn);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public void releasePayable(PayableKind kind, UUID id, UUID paymentId) {
        payables.release(kind, id, paymentId);
    }

    @Transactional(readOnly = true)
    @Override
    public ContributionAmounts contributionsDue(UUID legalEntityId, YearMonth month) {
        return contributions.due(legalEntityId, month);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public void settleContributions(
            UUID legalEntityId, YearMonth month, ContributionAmounts amounts, UUID paymentId, LocalDate paidOn) {
        contributions.settle(legalEntityId, month, amounts, paymentId, paidOn);
    }

    @Transactional(readOnly = true)
    @Override
    public PayrollBalances payrollBalances(LocalDate date) {
        return contributions.balances(date);
    }
}
