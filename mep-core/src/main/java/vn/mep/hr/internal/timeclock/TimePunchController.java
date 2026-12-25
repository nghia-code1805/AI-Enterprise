package vn.mep.hr.internal.timeclock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;

/** Lượt quẹt thẻ ({@code /api/time-punches}); quyền kiểm ở {@link TimePunchService}. */
@RestController
@Profile("api")
@RequestMapping("/api/time-punches")
public class TimePunchController {

    private final TimePunchService service;

    TimePunchController(TimePunchService service) {
        this.service = service;
    }

    /** {@code unmatched=true} chỉ lấy lượt của thẻ chưa gán cho ai ở ngày quẹt. */
    @GetMapping
    public CursorPage<TimePunch> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID employeeId,
            @RequestParam(defaultValue = "false") boolean unmatched,
            CursorQuery cursor) {
        return service.page(from, to, employeeId, unmatched, cursor);
    }

    @PostMapping
    public ResponseEntity<TimePunch> add(@Valid @RequestBody TimePunchAddRequest request) {
        TimePunch punch = service.add(
                request.employeeId(), request.punchedAt(), request.reason().strip());
        return ResponseEntity.created(URI.create("/api/time-punches/" + punch.id()))
                .body(punch);
    }

    @PostMapping("/{id}/void")
    public TimePunch markVoided(@PathVariable UUID id, @Valid @RequestBody TimePunchVoidRequest request) {
        return service.markVoided(id, request.reason().strip());
    }

    public record TimePunchAddRequest(
            @NotNull UUID employeeId,
            @NotNull Instant punchedAt,
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    public record TimePunchVoidRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}
}
