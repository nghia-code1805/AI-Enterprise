package vn.mep.manufacturing.internal.schedule;

import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Các lần xếp lịch xưởng ({@code /api/schedule-runs}); quyền kiểm ở {@link ScheduleService}. */
@RestController
@Profile("api")
@RequestMapping(ScheduleRunController.BASE_PATH)
public class ScheduleRunController {

    static final String BASE_PATH = "/api/schedule-runs";

    private final ScheduleService service;
    private final ScheduleQueries queries;

    ScheduleRunController(ScheduleService service, ScheduleQueries queries) {
        this.service = service;
        this.queries = queries;
    }

    @GetMapping
    public PageResult<ScheduleRunSummaryView> list(
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(pageQuery.toPageable())).map(ScheduleRunController::summary);
    }

    /** Yêu cầu xếp: core-worker xếp sau đó, giao diện biết xong qua {@code GET /api/updates} (topic {@code mfg.schedule_run}). */
    @PostMapping
    public ResponseEntity<ScheduleRunSummaryView> request(@Valid @RequestBody ScheduleRunCreateRequest request) {
        ScheduleRun run = service.request(request.until());
        return ResponseEntity.accepted()
                .location(URI.create(BASE_PATH + "/" + run.requireId()))
                .body(summary(run));
    }

    /** Một lần chạy kèm vấn đề của nó; lần đã bị lần sau thay chỉ còn dòng tổng hợp. */
    @GetMapping("/{id}")
    public ScheduleRunView get(@PathVariable UUID id) {
        return new ScheduleRunView(summary(service.get(id)), queries.issues(id));
    }

    private static ScheduleRunSummaryView summary(ScheduleRun run) {
        Long wait = run.getBottleneckWaitMinutes();
        return new ScheduleRunSummaryView(
                run.requireId(),
                run.getBaseAt(),
                run.getUntilDate(),
                run.getStatus(),
                Objects.requireNonNull(run.getCreatedAt(), "createdAt"),
                Objects.requireNonNull(run.getCreatedBy(), "createdBy"),
                run.getFinishedAt(),
                run.getOrderCount(),
                run.getLateCount(),
                run.getUnscheduledCount(),
                run.getBottleneckWorkCenterId(),
                wait == null ? null : ScheduleQueries.hours(wait));
    }

    /** @param until ngày cuối của lịch, tối đa 180 ngày; trống là 60 ngày */
    public record ScheduleRunCreateRequest(@Nullable LocalDate until) {}

    /**
     * @param baseAt                 giờ gốc: lịch tính từ lúc này
     * @param unscheduledCount       lệnh còn công đoạn chưa có giờ
     * @param bottleneckWorkCenterId trung tâm mà các lệnh trễ chờ nhiều nhất; trống khi không lệnh trễ nào phải chờ
     */
    public record ScheduleRunSummaryView(
            UUID id,
            Instant baseAt,
            LocalDate until,
            ScheduleRunStatus status,
            Instant requestedAt,
            UUID requestedBy,
            @Nullable Instant finishedAt,
            int orderCount,
            int lateCount,
            int unscheduledCount,
            @Nullable UUID bottleneckWorkCenterId,
            @Nullable BigDecimal bottleneckWaitHours) {}

    public record ScheduleRunView(ScheduleRunSummaryView run, List<ScheduleQueries.ScheduleIssueView> issues) {}
}
