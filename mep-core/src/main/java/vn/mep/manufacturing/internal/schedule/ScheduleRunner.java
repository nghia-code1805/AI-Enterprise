package vn.mep.manufacturing.internal.schedule;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Chạy một lần xếp lịch: đọc đầu vào, xếp, thay kết quả của lần trước, trong một transaction (ADR 0065). Không ghi gì vào lệnh sản xuất.
 * Vấn đề nghiệp vụ ghi vào {@code mfg.schedule_issue}; ngoại lệ ra khỏi đây chỉ là lỗi kỹ thuật và outbox sẽ thử lại từ đầu.
 */
@Service
class ScheduleRunner {

    private static final List<String> RESULTS =
            List.of("schedule_operation", "schedule_order", "schedule_load", "schedule_issue");

    private static final String INSERT_OPERATION = insert(
            "schedule_operation",
            "production_order_id, production_order_operation_id, work_center_id, lane_no, equipment_id, equipment_code, quantity,"
                    + " start_at, end_at, wait_minutes, pinned",
            ":order, :operation, :center, :lane, :equipment, :equipmentCode, :quantity, :start, :end, :wait, :pinned");

    private static final String INSERT_ORDER = insert(
            "schedule_order",
            "production_order_id, finish_at, due_date, late, late_days, wait_minutes, longest_wait_center_id, shortage_quantity",
            ":order, :finish, :due, :late, :lateDays, :wait, :center, :shortage");

    private static final String INSERT_LOAD = insert(
            "schedule_load",
            "work_center_id, work_date, available_minutes, scheduled_minutes",
            ":center, :day, :available, :scheduled");

    private static final String INSERT_ISSUE = insert(
            "schedule_issue",
            "line_no, kind, production_order_id, production_order_operation_id, work_center_id, message",
            ":line, :kind, :order, :operation, :center, :message");

    private final ScheduleRunRepository runs;
    private final ScheduleInputs inputs;
    private final NamedParameterJdbcTemplate jdbc;
    private final PlatformApi platform;
    private final Clock clock;

    ScheduleRunner(
            ScheduleRunRepository runs,
            ScheduleInputs inputs,
            NamedParameterJdbcTemplate jdbc,
            PlatformApi platform,
            Clock clock) {
        this.runs = runs;
        this.inputs = inputs;
        this.jdbc = jdbc;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:create')")
    @Transactional
    void run(UUID runId) {
        ScheduleRun run = runs.findForUpdate(runId)
                .orElseThrow(() -> new IllegalStateException("Không có lần xếp lịch " + runId));
        if (run.getStatus() != ScheduleRunStatus.REQUESTED) {
            return;
        }
        ScheduleInputs.Read read = inputs.read(
                LocalDateTime.ofInstant(run.getBaseAt(), clock.getZone()), run.getUntilDate(), clock.getZone());
        ScheduleCalculator.Result result = ScheduleCalculator.calculate(read.input());
        List<ScheduleCalculator.Issue> issues = new ArrayList<>(read.issues());
        issues.addAll(result.issues());
        replaceResults(run, result, issues);
        ScheduleCalculator.Bottleneck bottleneck = result.bottleneck();
        run.done(
                new ScheduleRun.Summary(
                        result.orders().size(),
                        count(result.orders().stream()
                                .filter(ScheduleCalculator.Outcome::late)
                                .count()),
                        count(result.orders().stream()
                                .filter(order -> order.finish() == null)
                                .count()),
                        bottleneck == null ? null : bottleneck.workCenterId(),
                        bottleneck == null ? null : bottleneck.waitMinutes()),
                clock.instant());
        runs.saveAndFlush(run);
        platform.notifyChange(ScheduleService.TOPIC, runId);
    }

    private void replaceResults(
            ScheduleRun run, ScheduleCalculator.Result result, List<ScheduleCalculator.Issue> issues) {
        RESULTS.forEach(table -> jdbc.update("delete from mfg." + table, new MapSqlParameterSource()));
        write(
                INSERT_OPERATION,
                result.operations().stream()
                        .map(line -> row(run).addValue("order", line.orderId())
                                .addValue("operation", line.operationId())
                                .addValue("center", line.workCenterId())
                                .addValue("lane", line.laneNo() == 0 ? null : line.laneNo())
                                .addValue("equipment", line.equipmentId())
                                .addValue("equipmentCode", line.equipmentCode())
                                .addValue("quantity", line.quantity())
                                .addValue("start", timestamp(line.start()))
                                .addValue("end", timestamp(line.end()))
                                .addValue("wait", line.waitMinutes())
                                .addValue("pinned", line.pinned()))
                        .toList());
        write(
                INSERT_ORDER,
                result.orders().stream()
                        .map(order -> row(run).addValue("order", order.orderId())
                                .addValue("finish", timestamp(order.finish()))
                                .addValue("due", order.dueDate())
                                .addValue("late", order.late())
                                .addValue("lateDays", order.lateDays())
                                .addValue("wait", order.waitMinutes())
                                .addValue("center", order.longestWait())
                                .addValue("shortage", order.shortage()))
                        .toList());
        write(
                INSERT_LOAD,
                result.load().stream()
                        .map(load -> row(run).addValue("center", load.workCenterId())
                                .addValue("day", load.day())
                                .addValue("available", load.availableMinutes())
                                .addValue("scheduled", load.scheduledMinutes()))
                        .toList());
        List<MapSqlParameterSource> issueRows = new ArrayList<>();
        for (ScheduleCalculator.Issue issue : issues) {
            issueRows.add(row(run).addValue("line", issueRows.size() + 1)
                    .addValue("kind", issue.kind().name())
                    .addValue("order", issue.orderId())
                    .addValue("operation", issue.operationId())
                    .addValue("center", issue.workCenterId())
                    .addValue("message", issue.message()));
        }
        write(INSERT_ISSUE, issueRows);
    }

    private void write(String sql, List<MapSqlParameterSource> rows) {
        jdbc.batchUpdate(sql, rows.toArray(SqlParameterSource[]::new));
    }

    /** Người tạo ghi trên dòng kết quả là người đã yêu cầu: ở worker không có người dùng đăng nhập. */
    private MapSqlParameterSource row(ScheduleRun run) {
        return new MapSqlParameterSource("id", Ids.newId())
                .addValue("tenant", TenantContext.requireTenantId())
                .addValue("run", run.requireId())
                .addValue("now", Timestamp.from(clock.instant()))
                .addValue("actor", Objects.requireNonNull(run.getCreatedBy(), "createdBy"));
    }

    private @Nullable Timestamp timestamp(@Nullable LocalDateTime local) {
        return local == null
                ? null
                : Timestamp.from(local.atZone(clock.getZone()).toInstant());
    }

    private static int count(long rows) {
        return Math.toIntExact(rows);
    }

    private static String insert(String table, String columns, String values) {
        return "insert into mfg." + table + " (id, tenant_id, schedule_run_id, " + columns
                + ", version, created_at, created_by, updated_at, updated_by) values (:id, :tenant, :run, " + values
                + ", 0, :now, :actor, :now, :actor)";
    }
}
