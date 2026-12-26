package vn.mep.hr.internal.pin;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.WorkerIdentity;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.platform.kernel.BusinessException;

/** Kiểm mã thẻ cùng PIN và đặt PIN. Không kiểm quyền: người gọi đã kiểm. */
@Component
public class WorkerPins {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK_TIME = Duration.ofMinutes(15);

    private static final String CANDIDATE = """
            select p.id, p.pin_hash, p.change_required, p.failed_attempts, p.locked_until,
                e.id as employee_id, e.code, e.full_name, e.org_unit_id, e.status
            from hr.employee_pin p
                join hr.employee e on e.id = p.employee_id
            """;

    private final JdbcClient jdbc;
    private final EmployeePinRepository pins;
    private final StaffDirectory staff;
    private final Clock clock;
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();
    /** Băm với mã này khi không có PIN để so, cho mọi lần từ chối tốn thời gian như nhau. */
    private final String decoy = encoder.encode("000000");

    WorkerPins(JdbcClient jdbc, EmployeePinRepository pins, StaffDirectory staff, Clock clock) {
        this.jdbc = jdbc;
        this.pins = pins;
        this.staff = staff;
        this.clock = clock;
    }

    private record Candidate(
            UUID pinId,
            EmployeeInfo employee,
            String hash,
            boolean changeRequired,
            int failures,
            @Nullable Instant lockedUntil) {}

    /**
     * Người giữ thẻ, nếu PIN đúng; rỗng khi sai thẻ, sai PIN, chưa có PIN, đã nghỉ việc hoặc đang bị khóa. Chạy trong transaction riêng để số
     * lần sai còn lại dù người gọi từ chối yêu cầu; dòng PIN bị khóa tới khi xong nên các lần thử cùng lúc được đếm đủ.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<WorkerIdentity> identify(String cardNo, String pin) {
        LocalDate today = LocalDate.now(clock);
        return check(holder(cardNo.strip().toUpperCase(Locale.ROOT), today), pin, today);
    }

    /** Hỏi lại PIN của một người đã nhận diện; đếm và khóa chung với {@link #identify}. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean verify(UUID employeeId, String pin) {
        return check(owner(employeeId), pin, LocalDate.now(clock)).isPresent();
    }

    private Optional<WorkerIdentity> check(Optional<Candidate> candidate, String pin, LocalDate today) {
        Instant now = clock.instant();
        Candidate found = candidate
                .filter(person -> employed(person.employee().id(), today))
                .orElse(null);
        if (found == null || (found.lockedUntil() != null && now.isBefore(found.lockedUntil()))) {
            encoder.matches(pin, decoy);
            return Optional.empty();
        }
        if (encoder.matches(pin, found.hash())) {
            if (found.failures() > 0) {
                record(found.pinId(), 0, null);
            }
            return Optional.of(new WorkerIdentity(found.employee(), found.changeRequired()));
        }
        // Khóa đã hết hạn thì đếm lại từ đầu.
        int failures = (found.lockedUntil() == null ? found.failures() : 0) + 1;
        record(found.pinId(), failures, failures >= MAX_FAILURES ? now.plus(LOCK_TIME) : null);
        return Optional.empty();
    }

    /** Sinh PIN mới, chỉ trả ở đây; PIN cũ hết tác dụng và khóa được mở. */
    @Transactional(propagation = Propagation.MANDATORY)
    String issue(UUID employeeId) {
        String pin = PinRules.generate();
        EmployeePin row = pins.findForUpdate(employeeId).orElseGet(() -> new EmployeePin(employeeId));
        row.set(hash(pin), true);
        pins.saveAndFlush(row);
        return pin;
    }

    /** @throws BusinessException {@code PIN_INVALID} khi PIN mới dễ đoán hoặc trùng PIN đang dùng */
    @Transactional(propagation = Propagation.MANDATORY)
    public void change(UUID employeeId, String newPin) {
        EmployeePin row = pins.findForUpdate(employeeId)
                .orElseThrow(() -> new BusinessException(HrErrorCode.PIN_INVALID, "PIN của bạn đã bị thu hồi."));
        if (!PinRules.acceptable(newPin)) {
            throw new BusinessException(
                    HrErrorCode.PIN_INVALID,
                    "PIN gồm sáu số, không dùng một số lặp lại hay dãy số liền nhau như 123456.");
        }
        if (encoder.matches(newPin, row.getPinHash())) {
            throw new BusinessException(HrErrorCode.PIN_INVALID, "PIN mới phải khác PIN đang dùng.");
        }
        row.set(hash(newPin), false);
        pins.saveAndFlush(row);
    }

    private String hash(String pin) {
        String hash = encoder.encode(pin);
        if (hash == null) {
            throw new IllegalStateException("Không băm được PIN");
        }
        return hash;
    }

    private boolean employed(UUID employeeId, LocalDate today) {
        StaffDirectory.Staff member = staff.of(List.of(employeeId)).get(employeeId);
        return member != null && member.active() && member.employedOn(today);
    }

    private Optional<Candidate> holder(String cardNo, LocalDate today) {
        return candidate(jdbc.sql(CANDIDATE + """
                            join hr.time_card c on c.employee_id = e.id
                        where c.card_no = :card and c.valid_from <= :today and (c.valid_to is null or c.valid_to >= :today)
                        for update of p
                        """).param("card", cardNo).param("today", today));
    }

    private Optional<Candidate> owner(UUID employeeId) {
        return candidate(
                jdbc.sql(CANDIDATE + "where e.id = :id for update of p").param("id", employeeId));
    }

    private static Optional<Candidate> candidate(JdbcClient.StatementSpec query) {
        return query.query((rs, row) -> {
                    Timestamp locked = rs.getTimestamp("locked_until");
                    return new Candidate(
                            rs.getObject("id", UUID.class),
                            new EmployeeInfo(
                                    rs.getObject("employee_id", UUID.class),
                                    rs.getString("code"),
                                    rs.getString("full_name"),
                                    rs.getObject("org_unit_id", UUID.class),
                                    "ACTIVE".equals(rs.getString("status"))),
                            rs.getString("pin_hash"),
                            rs.getBoolean("change_required"),
                            rs.getInt("failed_attempts"),
                            locked == null ? null : locked.toInstant());
                })
                .optional();
    }

    private void record(UUID pinId, int failures, @Nullable Instant lockedUntil) {
        jdbc.sql("update hr.employee_pin set failed_attempts = :failures, locked_until = :locked where id = :id")
                .param("failures", failures)
                .param("locked", lockedUntil == null ? null : Timestamp.from(lockedUntil))
                .param("id", pinId)
                .update();
    }
}
