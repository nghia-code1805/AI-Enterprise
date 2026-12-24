package vn.mep.quality.internal.inspection;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** API tiêu chuẩn kiểm tra ({@code /api/inspection-plans}). */
@RestController
@Profile("api")
@RequestMapping(InspectionPlanController.BASE_PATH)
public class InspectionPlanController {

    static final String BASE_PATH = "/api/inspection-plans";

    private final InspectionPlanService service;

    InspectionPlanController(InspectionPlanService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<InspectionPlanSummaryView> list(
            @RequestParam(required = false) @Nullable UUID itemId,
            @RequestParam(required = false) @Nullable InspectionStage stage,
            @RequestParam(required = false) @Nullable PlanStatus status,
            @SortableBy(
                            value = {"versionNo", "createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(itemId, stage, status, pageQuery.toPageable()))
                .map(InspectionPlanController::summary);
    }

    @GetMapping("/{id}")
    public ResponseEntity<InspectionPlanView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<InspectionPlanView> create(@Valid @RequestBody InspectionPlanCreateRequest request) {
        InspectionPlan plan = service.create(
                request.itemId(), request.stage(), content(request.sampleSize(), request.note(), request.criteria()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + plan.requireId()))
                .eTag(ETags.of(plan))
                .body(view(plan));
    }

    @PutMapping("/{id}")
    public ResponseEntity<InspectionPlanView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody InspectionPlanUpdateRequest request) {
        return withETag(service.update(
                id, ETags.parseIfMatch(ifMatch), content(request.sampleSize(), request.note(), request.criteria())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    /** Đưa vào dùng; bản đang dùng của cùng mặt hàng và khâu ngừng cùng lúc. */
    @PostMapping("/{id}/activate")
    public ResponseEntity<InspectionPlanView> activate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.activate(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<InspectionPlanView> deactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.deactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    private static InspectionPlanService.Content content(
            BigDecimal sampleSize, @Nullable String note, List<InspectionCriterionRequest> criteria) {
        return new InspectionPlanService.Content(
                sampleSize,
                note == null || note.isBlank() ? null : note.strip(),
                criteria.stream()
                        .map(line -> new Criterion(line.name(), line.kind(), line.lowerLimit(), line.upperLimit()))
                        .toList());
    }

    private static ResponseEntity<InspectionPlanView> withETag(InspectionPlan plan) {
        return ResponseEntity.ok().eTag(ETags.of(plan)).body(view(plan));
    }

    private static InspectionPlanSummaryView summary(InspectionPlan plan) {
        return new InspectionPlanSummaryView(
                plan.requireId(),
                plan.getItemId(),
                plan.getStage(),
                plan.getVersionNo(),
                plan.getSampleSize(),
                plan.getStatus(),
                Objects.requireNonNull(plan.getVersion(), "version"));
    }

    private static InspectionPlanView view(InspectionPlan plan) {
        return new InspectionPlanView(
                plan.requireId(),
                plan.getItemId(),
                plan.getStage(),
                plan.getVersionNo(),
                plan.getSampleSize(),
                plan.getStatus(),
                plan.getNote(),
                plan.sortedCriteria().stream()
                        .map(line -> {
                            Criterion content = line.content();
                            return new InspectionCriterionView(
                                    line.getLineNo(),
                                    content.name(),
                                    content.kind(),
                                    content.lowerLimit(),
                                    content.upperLimit());
                        })
                        .toList(),
                Objects.requireNonNull(plan.getVersion(), "version"));
    }

    /** {@code sampleSize}: số mẫu tối thiểu theo đơn vị cơ sở; lô nhỏ hơn thì kiểm cả lô. */
    public record InspectionPlanCreateRequest(
            @NotNull UUID itemId,
            @NotNull InspectionStage stage,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal sampleSize,
            @Nullable @Size(max = 500) String note,
            @NotNull @Size(max = 100) List<@NotNull @Valid InspectionCriterionRequest> criteria) {}

    public record InspectionPlanUpdateRequest(
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal sampleSize,
            @Nullable @Size(max = 500) String note,
            @NotNull @Size(max = 100) List<@NotNull @Valid InspectionCriterionRequest> criteria) {}

    public record InspectionCriterionRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull CriterionKind kind,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal lowerLimit,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal upperLimit) {}

    public record InspectionPlanSummaryView(
            UUID id,
            UUID itemId,
            InspectionStage stage,
            int versionNo,
            BigDecimal sampleSize,
            PlanStatus status,
            long version) {}

    public record InspectionCriterionView(
            int lineNo,
            String name,
            CriterionKind kind,
            @Nullable BigDecimal lowerLimit,
            @Nullable BigDecimal upperLimit) {}

    public record InspectionPlanView(
            UUID id,
            UUID itemId,
            InspectionStage stage,
            int versionNo,
            BigDecimal sampleSize,
            PlanStatus status,
            @Nullable String note,
            List<InspectionCriterionView> criteria,
            long version) {}
}
