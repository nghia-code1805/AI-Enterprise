package vn.mep.manufacturing.internal.planning;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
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

/** Dòng kế hoạch sản xuất tổng ({@code /api/plan-lines}); {@code from}, {@code to} lọc theo ngày cần; quyền kiểm ở {@link PlanLineService}. */
@RestController
@Profile("api")
@RequestMapping(PlanLineController.BASE_PATH)
public class PlanLineController {

    static final String BASE_PATH = "/api/plan-lines";

    private final PlanLineService service;

    PlanLineController(PlanLineService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<PlanLineView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @SortableBy(
                            value = {"dueDate", "createdAt"},
                            defaultSort = "dueDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, pageQuery.toPageable())).map(PlanLineController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<PlanLineView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<PlanLineView> create(@Valid @RequestBody PlanLineCreateRequest request) {
        PlanLine created = service.create(
                request.itemId(), new PlanLine.Content(request.dueDate(), request.quantity(), request.note()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<PlanLineView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PlanLineUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                new PlanLine.Content(request.dueDate(), request.quantity(), request.note())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<PlanLineView> withETag(PlanLine entity) {
        return ResponseEntity.ok().eTag(ETags.of(entity)).body(view(entity));
    }

    private static PlanLineView view(PlanLine entity) {
        return new PlanLineView(
                entity.requireId(),
                entity.getItemId(),
                entity.getDueDate(),
                entity.getQuantity(),
                entity.getNote(),
                Objects.requireNonNull(entity.getVersion(), "version"));
    }

    public record PlanLineCreateRequest(
            @NotNull UUID itemId,
            @NotNull LocalDate dueDate,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal quantity,
            @Nullable @Size(max = 500) String note) {}

    public record PlanLineUpdateRequest(
            @NotNull LocalDate dueDate,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal quantity,
            @Nullable @Size(max = 500) String note) {}

    public record PlanLineView(
            UUID id,
            UUID itemId,
            LocalDate dueDate,
            BigDecimal quantity,
            @Nullable String note,
            long version) {}
}
