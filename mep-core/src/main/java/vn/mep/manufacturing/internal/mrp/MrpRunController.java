package vn.mep.manufacturing.internal.mrp;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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

/** Các lần chạy MRP ({@code /api/mrp-runs}); quyền kiểm ở {@link MrpService}. */
@RestController
@Profile("api")
@RequestMapping(MrpRunController.BASE_PATH)
public class MrpRunController {

    static final String BASE_PATH = "/api/mrp-runs";

    private final MrpService service;

    MrpRunController(MrpService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<MrpRunSummaryView> list(
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(pageQuery.toPageable())).map(MrpRunController::summary);
    }

    /** Yêu cầu chạy: core-worker tính sau đó, giao diện biết xong qua {@code GET /api/updates} (topic {@code mfg.mrp_run}). */
    @PostMapping
    public ResponseEntity<MrpRunSummaryView> request(@Valid @RequestBody MrpRunCreateRequest request) {
        MrpRun run = service.request(request.to());
        return ResponseEntity.accepted()
                .location(URI.create(BASE_PATH + "/" + run.requireId()))
                .body(summary(run));
    }

    /** Một lần chạy kèm các vấn đề của nó. */
    @GetMapping("/{id}")
    public MrpRunView get(@PathVariable UUID id) {
        MrpRunSummaryView run = summary(service.get(id));
        return new MrpRunView(
                run.id(),
                run.fromDate(),
                run.toDate(),
                run.status(),
                run.requestedAt(),
                run.requestedBy(),
                run.finishedAt(),
                service.issues(id).stream()
                        .map(issue -> new MrpIssueView(issue.itemId(), issue.message()))
                        .toList());
    }

    private static MrpRunSummaryView summary(MrpRun run) {
        return new MrpRunSummaryView(
                run.requireId(),
                run.getFromDate(),
                run.getToDate(),
                run.getStatus(),
                Objects.requireNonNull(run.getCreatedAt(), "createdAt"),
                Objects.requireNonNull(run.getCreatedBy(), "createdBy"),
                run.getFinishedAt());
    }

    /** @param to ngày cuối của khoảng tính; ngày đầu luôn là hôm nay */
    public record MrpRunCreateRequest(@NotNull LocalDate to) {}

    public record MrpRunSummaryView(
            UUID id,
            LocalDate fromDate,
            LocalDate toDate,
            MrpRunStatus status,
            Instant requestedAt,
            UUID requestedBy,
            @Nullable Instant finishedAt) {}

    public record MrpRunView(
            UUID id,
            LocalDate fromDate,
            LocalDate toDate,
            MrpRunStatus status,
            Instant requestedAt,
            UUID requestedBy,
            @Nullable Instant finishedAt,
            List<MrpIssueView> issues) {}

    /** Vấn đề làm kết quả chưa đủ, ví dụ mặt hàng tự làm chưa có BOM hiệu lực. */
    public record MrpIssueView(UUID itemId, String message) {}
}
