package vn.mep.hr.internal.timeclock;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.ScheduledTenantTask;

/**
 * Xóa lượt quẹt quá {@value #RETENTION_MONTHS} tháng (ADR 0062 mục 10): bảng công đã duyệt giữ đủ số giờ, giữ lượt quẹt lâu hơn là giữ dữ
 * liệu cá nhân quá mức cần. Hàm database tự từ chối mốc mới hơn, nên đổi nhầm số ở đây cũng không mất dữ liệu gần đây.
 */
@Component
@Profile("worker")
class TimePunchPurgeTask implements ScheduledTenantTask {

    static final String NAME = "time-punch-purge";
    static final int RETENTION_MONTHS = 24;
    static final int BATCH_SIZE = 5000;

    private final JdbcClient jdbc;
    private final Clock clock;

    TimePunchPurgeTask(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Set<String> permissions() {
        return Set.of();
    }

    @Override
    public int runBatch() {
        LocalDate keepFrom = LocalDate.now(clock).minusMonths(RETENTION_MONTHS);
        return jdbc.sql("select hr.purge_time_punches(:before, :batch)")
                .param(
                        "before",
                        Timestamp.from(keepFrom.atStartOfDay(clock.getZone()).toInstant()))
                .param("batch", BATCH_SIZE)
                .query(Integer.class)
                .single();
    }
}
