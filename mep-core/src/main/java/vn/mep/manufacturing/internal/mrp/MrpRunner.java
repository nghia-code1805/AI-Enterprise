package vn.mep.manufacturing.internal.mrp;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Chạy một lần MRP: đọc đầu vào, tính, thay mọi đề xuất chưa chuyển đổi rồi ghi kết quả, trong một transaction (ADR 0053). Vấn đề nghiệp vụ
 * ghi vào {@code mfg.mrp_issue}; ngoại lệ ra khỏi đây chỉ là lỗi kỹ thuật và outbox sẽ thử lại từ đầu.
 */
@Service
class MrpRunner {

    private static final String INSERT_SUGGESTION = """
            insert into mfg.mrp_suggestion (id, tenant_id, mrp_run_id, kind, item_id, quantity, start_date, need_date, late,
                plan_demand, order_demand, dependent_demand, status, version, created_at, created_by, updated_at, updated_by)
            values (:id, :tenant, :run, :kind, :item, :quantity, :start, :need, :late, :plan, :order, :dependent, 'OPEN', 0,
                :now, :actor, :now, :actor)
            """;

    private static final String INSERT_ISSUE = """
            insert into mfg.mrp_issue (id, tenant_id, mrp_run_id, line_no, item_id, message, version, created_at, created_by,
                updated_at, updated_by)
            values (:id, :tenant, :run, :line, :item, :message, 0, :now, :actor, :now, :actor)
            """;

    private final MrpRunRepository runs;
    private final MrpInputs inputs;
    private final NamedParameterJdbcTemplate jdbc;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    MrpRunner(
            MrpRunRepository runs,
            MrpInputs inputs,
            NamedParameterJdbcTemplate jdbc,
            ManufacturingLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.runs = runs;
        this.inputs = inputs;
        this.jdbc = jdbc;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:create')")
    @Transactional
    void run(UUID runId) {
        MrpRun run = runs.findForUpdate(runId)
                .orElseThrow(() -> new IllegalStateException("Không có lần chạy MRP " + runId));
        if (run.getStatus() != MrpRunStatus.REQUESTED) {
            return;
        }
        locks.lock(MrpService.SUGGESTIONS_LOCK);
        MrpCalculator.Result result = MrpCalculator.calculate(inputs.read(run.getFromDate(), run.getToDate()));
        jdbc.update("delete from mfg.mrp_suggestion where status = 'OPEN'", new MapSqlParameterSource());
        List<SqlParameterSource> suggestions = new ArrayList<>();
        for (MrpCalculator.Suggested line : result.suggestions()) {
            suggestions.add(row(run, line.itemId())
                    .addValue("kind", line.kind().name())
                    .addValue("quantity", line.quantity())
                    .addValue("start", line.startDate())
                    .addValue("need", line.needDate())
                    .addValue("late", line.late())
                    .addValue("plan", line.planDemand())
                    .addValue("order", line.orderDemand())
                    .addValue("dependent", line.dependentDemand()));
        }
        jdbc.batchUpdate(INSERT_SUGGESTION, suggestions.toArray(SqlParameterSource[]::new));
        List<SqlParameterSource> issues = new ArrayList<>();
        for (MrpCalculator.Issue issue : result.issues()) {
            issues.add(
                    row(run, issue.itemId()).addValue("line", issues.size() + 1).addValue("message", issue.message()));
        }
        jdbc.batchUpdate(INSERT_ISSUE, issues.toArray(SqlParameterSource[]::new));
        run.finish(MrpRunStatus.DONE, clock.instant());
        runs.saveAndFlush(run);
        platform.notifyChange(MrpService.TOPIC, runId);
    }

    /** Người tạo ghi trên dòng kết quả là người đã yêu cầu chạy: ở worker không có người dùng đăng nhập. */
    private MapSqlParameterSource row(MrpRun run, UUID itemId) {
        return new MapSqlParameterSource("id", Ids.newId())
                .addValue("tenant", TenantContext.requireTenantId())
                .addValue("run", run.requireId())
                .addValue("item", itemId)
                .addValue("now", Timestamp.from(clock.instant()))
                .addValue("actor", Objects.requireNonNull(run.getCreatedBy(), "createdBy"));
    }
}
