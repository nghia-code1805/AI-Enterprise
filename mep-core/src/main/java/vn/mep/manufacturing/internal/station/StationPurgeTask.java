package vn.mep.manufacturing.internal.station;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.ScheduledTenantTask;

/**
 * Xóa dòng việc ở trạm quá {@value #RETENTION_MONTHS} tháng đã vào phiếu báo ghi sổ hoặc đã loại, và phiên quá {@value #SESSION_DAYS} ngày (TK-114).
 * Phiếu báo giữ đủ giờ và số lượng. Hàm database tự từ chối mốc mới hơn, nên đổi nhầm số ở đây cũng không mất dữ liệu gần đây.
 */
@Component
@Profile("worker")
class StationPurgeTask implements ScheduledTenantTask {

    static final String NAME = "station-purge";
    static final int RETENTION_MONTHS = 24;
    static final int SESSION_DAYS = 30;
    private static final int BATCH_SIZE = 5000;

    private final JdbcClient jdbc;
    private final Clock clock;

    StationPurgeTask(JdbcClient jdbc, Clock clock) {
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
        int entries = jdbc.sql("select mfg.purge_station_entries(:before, :batch)")
                .param("before", LocalDate.now(clock).minusMonths(RETENTION_MONTHS))
                .param("batch", BATCH_SIZE)
                .query(Integer.class)
                .single();
        int sessions = jdbc.sql("""
                        delete from mfg.station_session where id in (
                            select id from mfg.station_session where last_used_at < :before order by last_used_at limit :batch)
                        """)
                .param("before", Timestamp.from(clock.instant().minus(Duration.ofDays(SESSION_DAYS))))
                .param("batch", BATCH_SIZE)
                .update();
        return entries + sessions;
    }
}
