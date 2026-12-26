package vn.mep.hr.internal.payout;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.CurrentUser;

/**
 * Phiếu chi lương, tạm ứng, bảo hiểm, thuế bị đảo (ADR 0067). Dấu của lần chi cũ giữ nguyên, việc hoàn lại ghi theo ngày, nên số còn phải trả ở một
 * ngày đã qua không đổi. Không kiểm quyền: người gọi đã kiểm quyền của phiếu chi. Khóa bảng lương, rồi đợt chi hoặc tạm ứng.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PaymentReversals {

    private final JdbcClient jdbc;
    private final Contributions contributions;
    private final PlatformApi platform;
    private final Clock clock;

    PaymentReversals(JdbcClient jdbc, Contributions contributions, PlatformApi platform, Clock clock) {
        this.jdbc = jdbc;
        this.contributions = contributions;
        this.platform = platform;
        this.clock = clock;
    }

    /** Vì sao chưa đảo được phiếu chi; rỗng là đảo được. Giữ khóa tới hết transaction nên câu trả lời không cũ đi. */
    public Optional<String> problem(UUID paymentId) {
        Optional<UUID> payout = lockPayout(paymentId);
        if (payout.isPresent()) {
            return exists(
                            "select 1 from hr.salary_payout_line where salary_payout_id = :id and status = 'RETURNED'",
                            payout.get())
                    ? Optional.of("Đợt chi đã có người được ghi ngân hàng trả lại tiền: lập phiếu thu hoàn lương cho"
                            + " những người còn lại, không đảo cả phiếu.")
                    : Optional.empty();
        }
        Optional<UUID> advance = lockAdvance(paymentId);
        if (advance.isPresent()) {
            return exists(
                            "select 1 from hr.salary_advance_line where salary_advance_id = :id"
                                    + " and deducted_payroll_id is not null",
                            advance.get())
                    ? Optional.of("Tạm ứng đã trừ vào bảng lương: đảo bảng lương đó trước.")
                    : Optional.empty();
        }
        contributions.lockMonthOf(paymentId);
        return Optional.empty();
    }

    /** Ghi việc hoàn lại ở ngày {@code on}. */
    public void reverse(UUID paymentId, UUID reversalId, LocalDate on, String reason) {
        problem(paymentId).ifPresent(problem -> {
            throw new IllegalStateException("Phiếu chi " + paymentId + " không đảo được: " + problem);
        });
        Timestamp now = Timestamp.from(clock.instant());
        UUID actor = CurrentUser.require().userId();
        Optional<UUID> payout = lockPayout(paymentId);
        Optional<UUID> advance = lockAdvance(paymentId);
        if (payout.isPresent()) {
            jdbc.sql("""
                            update hr.salary_payout_line set status = 'RETURNED', returned_on = :on, return_reason = :reason,
                                return_doc_id = :reversal, version = version + 1, updated_at = :now, updated_by = :actor
                            where salary_payout_id = :id and status = 'ACTIVE'
                            """)
                    .param("on", on)
                    .param("reason", reason)
                    .param("reversal", reversalId)
                    .param("now", now)
                    .param("actor", actor)
                    .param("id", payout.get())
                    .update();
            jdbc.sql("""
                            update hr.salary_payout set version = version + 1, updated_at = :now, updated_by = :actor
                            where id = :id
                            """)
                    .param("now", now)
                    .param("actor", actor)
                    .param("id", payout.get())
                    .update();
            platform.notifyChange(SalaryPayoutService.TOPIC, payout.get());
        } else if (advance.isPresent()) {
            jdbc.sql("""
                            update hr.salary_advance set returned_on = :on, return_doc_id = :reversal,
                                version = version + 1, updated_at = :now, updated_by = :actor
                            where id = :id
                            """)
                    .param("on", on)
                    .param("reversal", reversalId)
                    .param("now", now)
                    .param("actor", actor)
                    .param("id", advance.get())
                    .update();
            platform.notifyChange(SalaryAdvanceService.TOPIC, advance.get());
        } else {
            contributions.reverse(paymentId, reversalId, on);
        }
    }

    private Optional<UUID> lockPayout(UUID paymentId) {
        jdbc.sql("""
                        select id from hr.payroll where id = (select payroll_id from hr.salary_payout
                            where payment_id = :payment and status = 'PAID') for update
                        """).param("payment", paymentId).query(UUID.class).optional();
        return jdbc.sql("select id from hr.salary_payout where payment_id = :payment and status = 'PAID' for update")
                .param("payment", paymentId)
                .query(UUID.class)
                .optional();
    }

    private Optional<UUID> lockAdvance(UUID paymentId) {
        return jdbc.sql("""
                        select id from hr.salary_advance where payment_id = :payment and paid_on is not null for update
                        """).param("payment", paymentId).query(UUID.class).optional();
    }

    private boolean exists(String rows, UUID id) {
        return jdbc.sql("select exists (" + rows + ")")
                .param("id", id)
                .query(Boolean.class)
                .single();
    }
}
