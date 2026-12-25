package vn.mep.reporting.internal.production;

import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportPeriod;

/** Phần của mỗi lần dừng máy rơi vào kỳ báo cáo. Hai báo cáo dùng chung để cùng một lần dừng luôn ra cùng số giờ. */
final class DowntimeShares {

    /**
     * Lần dừng đã kết thúc có phần nằm trong kỳ; {@code lost_in_period} chia giờ mất theo tỷ lệ thời gian. Đi cùng {@link #bind}.
     */
    static final String ENDED = """
            select equipment_id, org_unit_id, work_center_id, work_center_code, work_center_name, reason, planned, started_at, lost_hours,
                lost_hours * extract(epoch from least(ended_at, :periodEnd) - greatest(started_at, :periodStart))
                    / extract(epoch from ended_at - started_at) as lost_in_period
            from bi.equipment_downtime
            where ended_at is not null and started_at < :periodEnd and ended_at > :periodStart
            """;

    /** Lần dừng bắt đầu trước khi hết kỳ mà chưa ghi giờ kết thúc: không có giờ mất để tính, chỉ đếm. */
    static final String ONGOING = """
            select equipment_id, org_unit_id, work_center_id, work_center_code, work_center_name
            from bi.equipment_downtime where ended_at is null and started_at < :periodEnd
            """;

    private DowntimeShares() {}

    static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, ReportPeriod period) {
        return statement.param("periodStart", period.start()).param("periodEnd", period.end());
    }

    static String ongoingNote(long count) {
        return "Có " + count + " lần dừng chưa ghi giờ kết thúc, chưa tính vào số giờ mất.";
    }
}
