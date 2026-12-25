package vn.mep.hr.internal.calendar;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalTime;
import java.util.List;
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
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/** Ca làm việc ({@code /api/shifts}); quyền kiểm ở {@link ShiftService}. */
@RestController
@Profile("api")
@RequestMapping("/api/shifts")
public class ShiftController {

    private final ShiftService service;

    ShiftController(ShiftService service) {
        this.service = service;
    }

    @GetMapping
    public List<ShiftView> list() {
        return service.list().stream().map(ShiftController::view).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<ShiftView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<ShiftView> create(@Valid @RequestBody ShiftCreateRequest request) {
        Shift shift = service.create(request.code().strip(), input(request.content(), ShiftStatus.ACTIVE));
        return ResponseEntity.created(URI.create("/api/shifts/" + shift.requireId()))
                .eTag(ETags.of(shift))
                .body(view(shift));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ShiftView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ShiftUpdateRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), input(request.content(), request.status())));
    }

    private static ShiftService.ShiftInput input(ShiftContentRequest request, ShiftStatus status) {
        return new ShiftService.ShiftInput(
                request.name().strip(),
                request.startTime(),
                request.endTime(),
                request.breakMinutes(),
                request.breakStart(),
                request.standardHours(),
                request.nightHours(),
                request.defaultShift(),
                status);
    }

    private static ResponseEntity<ShiftView> withETag(Shift shift) {
        return ResponseEntity.ok().eTag(ETags.of(shift)).body(view(shift));
    }

    private static ShiftView view(Shift shift) {
        Shift.Content content = shift.content();
        return new ShiftView(
                shift.requireId(),
                shift.getCode(),
                content.name(),
                content.startTime(),
                content.endTime(),
                content.breakMinutes(),
                content.breakStart(),
                content.standardHours(),
                content.nightHours(),
                content.defaultShift(),
                content.status(),
                Objects.requireNonNull(shift.getVersion(), "version"));
    }

    public record ShiftCreateRequest(
            @NotBlank @Size(max = 20) String code,
            @NotNull @Valid ShiftContentRequest content) {}

    public record ShiftUpdateRequest(
            @NotNull @Valid ShiftContentRequest content,
            @NotNull ShiftStatus status) {}

    /**
     * {@code endTime} không sau {@code startTime} là ca qua nửa đêm; {@code nightHours} trống thì hệ thống tính. Ca có nghỉ
     * mà không khai {@code breakStart} thì không suy ra công từ lượt quẹt thẻ được.
     */
    public record ShiftContentRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull LocalTime startTime,
            @NotNull LocalTime endTime,
            @Min(0) int breakMinutes,
            @Nullable LocalTime breakStart,
            @NotNull BigDecimal standardHours,
            @Nullable BigDecimal nightHours,
            boolean defaultShift) {}

    public record ShiftView(
            UUID id,
            String code,
            String name,
            LocalTime startTime,
            LocalTime endTime,
            int breakMinutes,
            @Nullable LocalTime breakStart,
            BigDecimal standardHours,
            BigDecimal nightHours,
            boolean defaultShift,
            ShiftStatus status,
            long version) {}
}
