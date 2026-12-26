package vn.mep.manufacturing.internal.schedule;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Đọc kết quả của lần xếp lịch xong gần nhất (thiết kế GĐ 5 lát 6 mục 5). */
@Service
@PreAuthorize("hasAuthority('manufacturing.plan:read')")
@Transactional(readOnly = true)
public class ScheduleQueries {

    private static final int MAX_LOAD_DAYS = 62;
    private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final JdbcClient jdbc;
    private final Clock clock;

    ScheduleQueries(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Một công đoạn trên lịch.
     *
     * @param laneNo      số chỗ làm từ 1; trống khi công đoạn không có giờ chuẩn
     * @param quantity    số còn phải làm lúc xếp
     * @param waitHours   giờ mở cửa của trung tâm từ lúc làm được tới lúc bắt đầu
     * @param orderClosed lệnh đã đóng sau khi xếp
     */
    public record ScheduledOperationView(
            UUID id,
            UUID scheduleRunId,
            UUID productionOrderId,
            String orderNo,
            UUID itemId,
            UUID operationId,
            int opNo,
            String operationName,
            UUID workCenterId,
            String workCenterCode,
            @Nullable Integer laneNo,
            @Nullable UUID equipmentId,
            @Nullable String equipmentCode,
            BigDecimal quantity,
            Instant startAt,
            Instant endAt,
            BigDecimal waitHours,
            boolean pinned,
            boolean orderClosed) {}

    /**
     * Một lệnh trên lịch.
     *
     * @param finishAt            trống khi còn công đoạn chưa xếp được
     * @param lateDays            trống khi chưa rõ ngày xong
     * @param longestWaitCenterId nơi chờ lâu nhất; lệnh trễ mà trống ở đây thì không phải do thiếu máy: bắt đầu muộn hoặc việc quá dài
     * @param shortageQuantity    số sẽ thiếu vì có hàng hỏng
     */
    public record ScheduledOrderView(
            UUID id,
            UUID scheduleRunId,
            UUID productionOrderId,
            String orderNo,
            UUID itemId,
            LocalDate dueDate,
            @Nullable Instant finishAt,
            boolean late,
            @Nullable Integer lateDays,
            BigDecimal waitHours,
            @Nullable UUID longestWaitCenterId,
            @Nullable String longestWaitCenterCode,
            BigDecimal shortageQuantity,
            boolean orderClosed) {}

    /**
     * Tải của một trung tâm trong một ngày; giờ của ca đêm thuộc ngày bắt đầu ca.
     *
     * @param availableHours giờ còn dùng được từ giờ gốc, mọi chỗ làm cộng lại, đã trừ bảo trì
     * @param loadPercent    trống khi không còn giờ nào
     */
    public record ScheduleLoadView(
            UUID workCenterId,
            String workCenterCode,
            LocalDate date,
            BigDecimal availableHours,
            BigDecimal scheduledHours,
            @Nullable BigDecimal loadPercent) {}

    public record ScheduleIssueView(
            ScheduleIssueKind kind,
            @Nullable UUID productionOrderId,
            @Nullable UUID operationId,
            @Nullable UUID workCenterId,
            String message) {}

    /** Các công đoạn có phần nằm trong khoảng ngày, theo giờ bắt đầu rồi chỗ làm. */
    public Page<ScheduledOperationView> operations(
            @Nullable UUID workCenterId, @Nullable LocalDate from, @Nullable LocalDate to, Pageable pageable) {
        String rows = """
                from mfg.schedule_operation s
                    join mfg.production_order o on o.id = s.production_order_id
                    join mfg.production_order_operation op on op.id = s.production_order_operation_id
                    join mfg.work_center w on w.id = s.work_center_id
                where (cast(:center as uuid) is null or s.work_center_id = :center)
                    and (cast(:from as timestamptz) is null or s.end_at >= :from)
                    and (cast(:until as timestamptz) is null or s.start_at < :until)
                """;
        Timestamp start = from == null ? null : startOf(from);
        Timestamp until = to == null ? null : startOf(to.plusDays(1));
        long total = jdbc.sql("select count(*) " + rows)
                .param("center", workCenterId)
                .param("from", start)
                .param("until", until)
                .query(Long.class)
                .single();
        List<ScheduledOperationView> lines = jdbc.sql(
                        """
                        select s.*, o.doc_no, o.item_id, o.closed_on is not null as closed, op.op_no, op.name, w.code
                        """ + rows + " order by s.start_at, w.code, s.lane_no, s.id limit :limit offset :offset")
                .param("center", workCenterId)
                .param("from", start)
                .param("until", until)
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, row) -> new ScheduledOperationView(
                        rs.getObject("id", UUID.class),
                        rs.getObject("schedule_run_id", UUID.class),
                        rs.getObject("production_order_id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("production_order_operation_id", UUID.class),
                        rs.getInt("op_no"),
                        rs.getString("name"),
                        rs.getObject("work_center_id", UUID.class),
                        rs.getString("code"),
                        rs.getObject("lane_no", Integer.class),
                        rs.getObject("equipment_id", UUID.class),
                        rs.getString("equipment_code"),
                        rs.getBigDecimal("quantity"),
                        rs.getTimestamp("start_at").toInstant(),
                        rs.getTimestamp("end_at").toInstant(),
                        hours(rs.getLong("wait_minutes")),
                        rs.getBoolean("pinned"),
                        rs.getBoolean("closed")))
                .list();
        return new PageImpl<>(lines, pageable, total);
    }

    /** Các lệnh theo hạn; {@code late} trống là mọi lệnh. */
    public Page<ScheduledOrderView> orders(@Nullable Boolean late, Pageable pageable) {
        String rows = """
                from mfg.schedule_order s
                    join mfg.production_order o on o.id = s.production_order_id
                    left join mfg.work_center w on w.id = s.longest_wait_center_id
                where (cast(:late as boolean) is null or s.late = :late)
                """;
        long total = jdbc.sql("select count(*) " + rows)
                .param("late", late)
                .query(Long.class)
                .single();
        List<ScheduledOrderView> lines = jdbc.sql(
                        "select s.*, o.doc_no, o.item_id, o.closed_on is not null as closed, w.code " + rows
                                + " order by s.due_date, o.doc_no, s.id limit :limit offset :offset")
                .param("late", late)
                .param("limit", pageable.getPageSize())
                .param("offset", pageable.getOffset())
                .query((rs, row) -> {
                    Timestamp finish = rs.getTimestamp("finish_at");
                    return new ScheduledOrderView(
                            rs.getObject("id", UUID.class),
                            rs.getObject("schedule_run_id", UUID.class),
                            rs.getObject("production_order_id", UUID.class),
                            rs.getString("doc_no"),
                            rs.getObject("item_id", UUID.class),
                            rs.getObject("due_date", LocalDate.class),
                            finish == null ? null : finish.toInstant(),
                            rs.getBoolean("late"),
                            rs.getObject("late_days", Integer.class),
                            hours(rs.getLong("wait_minutes")),
                            rs.getObject("longest_wait_center_id", UUID.class),
                            rs.getString("code"),
                            rs.getBigDecimal("shortage_quantity"),
                            rs.getBoolean("closed"));
                })
                .list();
        return new PageImpl<>(lines, pageable, total);
    }

    /** Tải theo trung tâm và ngày, tối đa 62 ngày; ngày trung tâm không mở cửa thì không có dòng. */
    public List<ScheduleLoadView> load(LocalDate from, LocalDate to) {
        if (to.isBefore(from) || to.isAfter(from.plusDays(MAX_LOAD_DAYS - 1L))) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("to", "Từ ngày đầu tới tối đa " + MAX_LOAD_DAYS + " ngày.")));
        }
        return jdbc.sql("""
                        select s.work_center_id, w.code, s.work_date, s.available_minutes, s.scheduled_minutes
                        from mfg.schedule_load s join mfg.work_center w on w.id = s.work_center_id
                        where s.work_date between :from and :to order by w.code, s.work_date
                        """)
                .param("from", from)
                .param("to", to)
                .query((rs, row) -> {
                    long available = rs.getLong("available_minutes");
                    long scheduled = rs.getLong("scheduled_minutes");
                    return new ScheduleLoadView(
                            rs.getObject("work_center_id", UUID.class),
                            rs.getString("code"),
                            rs.getObject("work_date", LocalDate.class),
                            hours(available),
                            hours(scheduled),
                            available == 0
                                    ? null
                                    : Amounts.divide(
                                            BigDecimal.valueOf(scheduled).multiply(HUNDRED),
                                            BigDecimal.valueOf(available),
                                            2));
                })
                .list();
    }

    /** Vấn đề của lần chạy; lần đã bị lần sau thay thì không còn. */
    public List<ScheduleIssueView> issues(UUID runId) {
        return jdbc.sql("""
                        select kind, production_order_id, production_order_operation_id, work_center_id, message
                        from mfg.schedule_issue where schedule_run_id = :run order by line_no
                        """)
                .param("run", runId)
                .query((rs, row) -> new ScheduleIssueView(
                        ScheduleIssueKind.valueOf(rs.getString("kind")),
                        rs.getObject("production_order_id", UUID.class),
                        rs.getObject("production_order_operation_id", UUID.class),
                        rs.getObject("work_center_id", UUID.class),
                        rs.getString("message")))
                .list();
    }

    static BigDecimal hours(long minutes) {
        return Amounts.divide(BigDecimal.valueOf(minutes), MINUTES_PER_HOUR, Amounts.QUANTITY_SCALE);
    }

    private Timestamp startOf(LocalDate day) {
        return Timestamp.from(day.atStartOfDay(clock.getZone()).toInstant());
    }
}
