package vn.mep.hr.internal.payout;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.SalaryReturn;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;

/**
 * Tiền lương ngân hàng trả lại nhìn từ phía phiếu thu hoàn lương (ADR 0067): giữ chỗ và nhả. Không kiểm quyền: người gọi đã kiểm quyền của phiếu
 * thu. Khóa đợt chi trước khi đọc dòng, như lúc nhân sự ghi trả lại.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class SalaryReturns {

    private static final String SELECT = """
            select l.id, p.org_unit_id, r.doc_no, l.returned_on, l.amount, right(l.account_no, 4) as account_suffix, l.return_doc_id
            from hr.salary_payout_line l
            join hr.salary_payout p on p.id = l.salary_payout_id
            join hr.payroll r on r.id = p.payroll_id
            where l.awaits_receipt
            """;

    private final JdbcClient jdbc;
    private final PlatformApi platform;
    private final Clock clock;

    SalaryReturns(JdbcClient jdbc, PlatformApi platform, Clock clock) {
        this.jdbc = jdbc;
        this.platform = platform;
        this.clock = clock;
    }

    /** Khoản chưa phiếu thu nào giữ, cũ trước. */
    public List<SalaryReturn> open() {
        return rows(jdbc.sql(SELECT + " and l.return_doc_id is null order by l.returned_on, r.doc_no, l.id"));
    }

    /** Các khoản có id này, kể cả đang được phiếu thu giữ; id lạ thì bỏ qua. */
    public List<SalaryReturn> find(Collection<UUID> payoutLineIds) {
        return payoutLineIds.isEmpty()
                ? List.of()
                : rows(jdbc.sql(SELECT + " and l.id in (:lines) order by l.returned_on, r.doc_no, l.id")
                        .param("lines", Set.copyOf(payoutLineIds)));
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code PAYABLE_NOT_OPEN} */
    public List<SalaryReturn> claim(Collection<UUID> payoutLineIds, UUID receiptId) {
        Set<UUID> lines = Set.copyOf(payoutLineIds);
        List<UUID> payouts = lockPayouts("l.id in (:lines)", "lines", lines);
        List<SalaryReturn> found = find(lines);
        if (found.size() != lines.size()) {
            throw new BusinessException(
                    CommonErrorCode.NOT_FOUND, "Có khoản lương không còn được ghi là ngân hàng trả lại.");
        }
        for (SalaryReturn item : found) {
            if (item.receiptId() != null && !item.receiptId().equals(receiptId)) {
                throw new BusinessException(
                        HrErrorCode.PAYABLE_NOT_OPEN,
                        "Khoản trả lại của bảng lương " + item.payrollNo() + " ngày " + item.returnedOn()
                                + " đã có phiếu thu khác.");
            }
        }
        if (found.stream().anyMatch(item -> item.receiptId() == null)) {
            hold(payouts, "return_doc_id = :receipt", "id in (:lines)", receiptId, lines);
        }
        return found;
    }

    /** Phiếu thu về nháp hoặc bị đảo: các khoản nó giữ chờ phiếu thu khác. */
    public void release(UUID receiptId) {
        List<UUID> payouts = lockPayouts("l.return_doc_id = :receipt", "receipt", receiptId);
        if (!payouts.isEmpty()) {
            hold(payouts, "return_doc_id = null", "return_doc_id = :receipt and awaits_receipt", receiptId, Set.of());
        }
    }

    private List<UUID> lockPayouts(String condition, String name, Object value) {
        return jdbc.sql("select p.id from hr.salary_payout p where p.id in (select l.salary_payout_id"
                        + " from hr.salary_payout_line l where l.awaits_receipt and " + condition
                        + ") order by p.id for update")
                .param(name, value)
                .query(UUID.class)
                .list();
    }

    /** Sửa dòng và tăng phiên bản đợt chi: {@code ETag} của đợt chi đổi theo. */
    private void hold(List<UUID> payouts, String set, String condition, UUID receiptId, Set<UUID> lines) {
        String touched = ", version = version + 1, updated_at = :now, updated_by = :actor where ";
        Timestamp now = Timestamp.from(clock.instant());
        UUID actor = CurrentUser.require().userId();
        JdbcClient.StatementSpec change = jdbc.sql("update hr.salary_payout_line set " + set + touched + condition)
                .param("receipt", receiptId)
                .param("now", now)
                .param("actor", actor);
        (lines.isEmpty() ? change : change.param("lines", lines)).update();
        jdbc.sql("update hr.salary_payout set version = version + 1, updated_at = :now, updated_by = :actor"
                        + " where id in (:payouts)")
                .param("now", now)
                .param("actor", actor)
                .param("payouts", payouts)
                .update();
        payouts.forEach(payout -> platform.notifyChange(SalaryPayoutService.TOPIC, payout));
    }

    private static List<SalaryReturn> rows(JdbcClient.StatementSpec statement) {
        return statement
                .query((rs, n) -> new SalaryReturn(
                        rs.getObject("id", UUID.class),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("returned_on", LocalDate.class),
                        rs.getBigDecimal("amount"),
                        rs.getString("account_suffix"),
                        rs.getObject("return_doc_id", UUID.class)))
                .list();
    }
}
