package vn.mep.hr.internal.timeclock;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.contracts.integration.TimePunchBatch;
import vn.mep.contracts.integration.TimePunchBatch.DevicePunch;
import vn.mep.contracts.integration.TimePunchReceipt;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.Ids;

/**
 * Nhận lượt quẹt máy chấm công tự gửi, do gateway chuyển (ADR 0062). Token của gateway không mang tenant: hàm {@code SECURITY DEFINER}
 * {@code hr.accept_time_punches} tự tra máy và doanh nghiệp theo mã băm của khóa. Quyền {@code integration.time-punch:write} chỉ của
 * client dịch vụ, không có trong {@code plt.permission}. Lượt đã có thì bỏ qua nên gửi lại an toàn.
 * <p>
 * Không {@code @Transactional}: đứng ngoài mọi tenant, một câu lệnh tự commit. Trả về nghĩa là đã ghi xong.
 */
@Service
public class DevicePunchService {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private final JdbcTemplate jdbc;
    private final Clock clock;

    DevicePunchService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @throws BusinessException {@code TIME_CLOCK_KEY_INVALID} khi không máy đang dùng nào mang khóa này; {@code VALIDATION} */
    @PreAuthorize("hasAuthority('integration.time-punch:write')")
    public TimePunchReceipt accept(TimePunchBatch batch) {
        if (CurrentUser.current().isPresent()) {
            throw new AccessDeniedException("Chỉ client dịch vụ được gửi lượt quẹt của máy");
        }
        String keyHash = batch.deviceKeySha256();
        List<DevicePunch> punches = batch.punches();
        if (keyHash == null
                || !SHA256.matcher(keyHash).matches()
                || punches == null
                || punches.size() > TimePunchBatch.MAX_PUNCHES) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Cần mã băm của khóa máy và tối đa " + TimePunchBatch.MAX_PUNCHES + " lượt quẹt.");
        }
        Instant now = clock.instant();
        List<String> cards = new ArrayList<>(punches.size());
        List<Timestamp> times = new ArrayList<>(punches.size());
        for (DevicePunch punch : punches) {
            String card = punch == null || punch.cardNo() == null ? null : TimeCardService.normalized(punch.cardNo());
            Instant at = punch == null || punch.punchedAt() == null
                    ? null
                    : punch.punchedAt().truncatedTo(ChronoUnit.SECONDS);
            if (card != null && at != null && PunchTimes.problem(at, now) == null) {
                cards.add(card);
                times.add(Timestamp.from(at));
            }
        }
        int rejected = punches.size() - cards.size();
        int accepted = write(keyHash, cards, times, rejected, now);
        if (accepted < 0) {
            throw new BusinessException(
                    HrErrorCode.TIME_CLOCK_KEY_INVALID, "Không máy chấm công đang dùng nào mang khóa này.");
        }
        return new TimePunchReceipt(accepted, cards.size() - accepted, rejected);
    }

    /** Số lượt mới; số âm khi không máy đang dùng nào mang khóa này. */
    private int write(String keyHash, List<String> cards, List<Timestamp> times, int rejected, Instant now) {
        Integer accepted = jdbc.query(
                connection -> {
                    PreparedStatement statement = connection.prepareStatement(
                            "select coalesce(hr.accept_time_punches(?, ?, ?, ?, ?, ?), -1)");
                    UUID[] ids = cards.stream().map(card -> Ids.newId()).toArray(UUID[]::new);
                    statement.setString(1, keyHash);
                    statement.setArray(2, connection.createArrayOf("uuid", ids));
                    statement.setArray(3, connection.createArrayOf("text", cards.toArray()));
                    statement.setArray(4, connection.createArrayOf("timestamptz", times.toArray()));
                    statement.setInt(5, rejected);
                    statement.setTimestamp(6, Timestamp.from(now));
                    return statement;
                },
                rs -> rs.next() ? rs.getInt(1) : -1);
        return Objects.requireNonNull(accepted, "accepted");
    }
}
