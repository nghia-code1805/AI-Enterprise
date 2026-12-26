package vn.mep.manufacturing.internal.schedule;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Ưu tiên lệnh và ghim giờ công đoạn; quyền kiểm ở {@link ScheduleAdjustmentService}. Có tác dụng từ lần xếp lịch sau. Nơi chưa đặt thì gửi
 * {@code If-Match: "0"}.
 */
@RestController
@Profile("api")
@RequestMapping("/api")
public class ScheduleAdjustmentController {

    private final ScheduleAdjustmentService service;

    ScheduleAdjustmentController(ScheduleAdjustmentService service) {
        this.service = service;
    }

    /** Thứ tự ưu tiên của các lệnh chưa đóng. */
    @GetMapping("/schedule-priorities")
    public PageResult<SchedulePriorityView> priorities(
            @SortableBy(
                            value = {"priority"},
                            defaultSort = "priority")
                    PageQuery pageQuery) {
        return PageResult.of(service.priorities(pageQuery.toPageable())).map(ScheduleAdjustmentController::view);
    }

    @PutMapping("/schedule-priorities/{productionOrderId}")
    public ResponseEntity<SchedulePriorityView> prioritize(
            @PathVariable UUID productionOrderId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SchedulePriorityRequest request) {
        SchedulePriority saved = service.prioritize(productionOrderId, ETags.parseIfMatch(ifMatch), request.priority());
        return ResponseEntity.ok().eTag(ETags.of(saved.revision())).body(view(saved));
    }

    @DeleteMapping("/schedule-priorities/{productionOrderId}")
    public ResponseEntity<Void> removePriority(
            @PathVariable UUID productionOrderId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.removePriority(productionOrderId, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    /** Giờ ghim của các lệnh chưa đóng. */
    @GetMapping("/schedule-pins")
    public PageResult<SchedulePinView> pins(
            @SortableBy(
                            value = {"startAt"},
                            defaultSort = "startAt")
                    PageQuery pageQuery) {
        return PageResult.of(service.pins(pageQuery.toPageable())).map(ScheduleAdjustmentController::view);
    }

    @PutMapping("/schedule-pins/{operationId}")
    public ResponseEntity<SchedulePinView> pin(
            @PathVariable UUID operationId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SchedulePinRequest request) {
        SchedulePin saved = service.pin(operationId, ETags.parseIfMatch(ifMatch), request.startAt());
        return ResponseEntity.ok().eTag(ETags.of(saved.revision())).body(view(saved));
    }

    @DeleteMapping("/schedule-pins/{operationId}")
    public ResponseEntity<Void> unpin(
            @PathVariable UUID operationId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.unpin(operationId, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static SchedulePriorityView view(SchedulePriority row) {
        return new SchedulePriorityView(row.getProductionOrderId(), row.getPriority(), row.revision());
    }

    private static SchedulePinView view(SchedulePin row) {
        return new SchedulePinView(row.getOperationId(), row.getStartAt(), row.revision());
    }

    /** Số nhỏ xếp trước. */
    public record SchedulePriorityRequest(
            @NotNull @Min(1) @Max(999) Integer priority) {}

    /** {@code revision} là số của {@code If-Match} khi đổi hoặc bỏ. */
    public record SchedulePriorityView(UUID productionOrderId, int priority, long revision) {}

    /** Bỏ phần giây. */
    public record SchedulePinRequest(@NotNull Instant startAt) {}

    /** {@code revision} là số của {@code If-Match} khi đổi hoặc bỏ. */
    public record SchedulePinView(UUID operationId, Instant startAt, long revision) {}
}
