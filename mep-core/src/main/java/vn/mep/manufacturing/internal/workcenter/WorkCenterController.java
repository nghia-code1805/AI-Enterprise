package vn.mep.manufacturing.internal.workcenter;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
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

/** Trung tâm công việc ({@code /api/work-centers}); quyền kiểm ở {@link WorkCenterService}. */
@RestController
@Profile("api")
@RequestMapping(WorkCenterController.BASE_PATH)
public class WorkCenterController {

    static final String BASE_PATH = "/api/work-centers";

    static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._/-]*$";

    private final WorkCenterService service;

    WorkCenterController(WorkCenterService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<WorkCenterView> list(
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(orgUnitId, pageQuery.toPageable())).map(WorkCenterController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<WorkCenterView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<WorkCenterView> create(@Valid @RequestBody WorkCenterCreateRequest request) {
        WorkCenter created = service.create(request.code(), request.name().strip(), request.orgUnitId());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<WorkCenterView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody WorkCenterUpdateRequest request) {
        return withETag(
                service.update(id, ETags.parseIfMatch(ifMatch), request.name().strip(), request.status()));
    }

    private static ResponseEntity<WorkCenterView> withETag(WorkCenter workCenter) {
        return ResponseEntity.ok().eTag(ETags.of(workCenter)).body(view(workCenter));
    }

    private static WorkCenterView view(WorkCenter workCenter) {
        return new WorkCenterView(
                workCenter.requireId(),
                workCenter.getCode(),
                workCenter.getName(),
                workCenter.getOrgUnitId(),
                workCenter.getStatus(),
                Objects.requireNonNull(workCenter.getVersion(), "version"));
    }

    public record WorkCenterCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull UUID orgUnitId) {}

    public record WorkCenterUpdateRequest(
            @NotBlank @Size(max = 200) String name, @NotNull WorkCenterStatus status) {}

    public record WorkCenterView(
            UUID id, String code, String name, UUID orgUnitId, WorkCenterStatus status, long version) {}
}
