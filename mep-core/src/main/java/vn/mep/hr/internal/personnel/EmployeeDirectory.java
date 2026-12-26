package vn.mep.hr.internal.personnel;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.RowMapper;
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
import vn.mep.hr.SalaryReturn;
import vn.mep.hr.WorkShift;
import vn.mep.hr.WorkerIdentity;
import vn.mep.hr.internal.PayrollMonths;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.hr.internal.payout.Contributions;
import vn.mep.hr.internal.payout.PayeeLists;
import vn.mep.hr.internal.payout.PaymentReversals;
import vn.mep.hr.internal.payout.SalaryPayables;
import vn.mep.hr.internal.payout.SalaryReturns;
import vn.mep.hr.internal.pin.WorkerPins;

/** Cài {@link HrApi} dưới RLS của tenant hiện tại: đọc nhân viên ở đây, phần bảng lương và chi lương ủy quyền cho {@link PayrollMonths}, {@link SalaryPayables}, {@link Contributions}. */
@Component
class EmployeeDirectory implements HrApi {

    private static final String SELECT = "select id, code, full_name, org_unit_id, status from hr.employee ";

    private static final RowMapper<EmployeeInfo> ROW = (rs, n) -> new EmployeeInfo(
            rs.getObject("id", UUID.class),
            rs.getString("code"),
            rs.getString("full_name"),
            rs.getObject("org_unit_id", UUID.class),
            EmployeeStatus.ACTIVE.name().equals(rs.getString("status")));

    private final JdbcClient jdbc;
    private final PayrollMonths months;
    private final SalaryPayables payables;
    private final Contributions contributions;
    private final PayeeLists payees;
    private final PaymentReversals reversals;
    private final SalaryReturns returns;
    private final WorkCalendars calendars;
    private final WorkerPins pins;

    EmployeeDirectory(
            JdbcClient jdbc,
            PayrollMonths months,
            SalaryPayables payables,
            Contributions contributions,
            PayeeLists payees,
            PaymentReversals reversals,
            SalaryReturns returns,
            WorkCalendars calendars,
            WorkerPins pins) {
        this.jdbc = jdbc;
        this.months = months;
        this.payables = payables;
        this.contributions = contributions;
        this.payees = payees;
        this.reversals = reversals;
        this.returns = returns;
        this.calendars = calendars;
        this.pins = pins;
    }

    @Transactional
    @Override
    public Optional<EmployeeInfo> employee(UUID employeeId) {
        return jdbc.sql(SELECT + "where id = :id for share")
                .param("id", employeeId)
                .query(ROW)
                .optional();
    }

    @Transactional(readOnly = true)
    @Override
    public Map<UUID, EmployeeInfo> employees(Collection<UUID> employeeIds) {
        if (employeeIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql(SELECT + "where id in (:ids)").param("ids", Set.copyOf(employeeIds)).query(ROW).list().stream()
                .collect(Collectors.toMap(EmployeeInfo::id, employee -> employee));
    }

    @Override
    public Optional<WorkerIdentity> identifyWorker(String cardNo, String pin) {
        return pins.identify(cardNo, pin);
    }

    @Override
    public boolean verifyWorkerPin(UUID employeeId, String pin) {
        return pins.verify(employeeId, pin);
    }

    @Override
    public void changeWorkerPin(UUID employeeId, String newPin) {
        pins.change(employeeId, newPin);
    }

    @Transactional
    @Override
    public Optional<UUID> employeeIdByCode(String code) {
        return jdbc.sql("select id from hr.employee where lower(code) = lower(:code)")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Transactional(readOnly = true)
    @Override
    public List<WorkShift> workShifts(Set<UUID> shiftIds) {
        return calendars.workShifts(shiftIds);
    }

    @Transactional(readOnly = true)
    @Override
    public Set<LocalDate> daysOff(LocalDate from, LocalDate to) {
        WorkCalendar calendar = calendars.between(from, to);
        return from.datesUntil(to.plusDays(1))
                .filter(date -> calendar.typeOf(date) != DayType.NORMAL)
                .collect(Collectors.toSet());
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

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public Optional<String> paymentReversalProblem(UUID paymentId) {
        return reversals.problem(paymentId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public void reversePayment(UUID paymentId, UUID reversalId, LocalDate on, String reason) {
        reversals.reverse(paymentId, reversalId, on, reason);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public List<SalaryReturn> openSalaryReturns() {
        return returns.open();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public List<SalaryReturn> salaryReturns(Collection<UUID> payoutLineIds) {
        return returns.find(payoutLineIds);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public List<SalaryReturn> claimSalaryReturns(Collection<UUID> payoutLineIds, UUID receiptId) {
        return returns.claim(payoutLineIds, receiptId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public void releaseSalaryReturns(UUID receiptId) {
        returns.release(receiptId);
    }

    @Transactional(readOnly = true)
    @Override
    public PayrollBalances payrollBalances(LocalDate date) {
        return contributions.balances(date);
    }
}
