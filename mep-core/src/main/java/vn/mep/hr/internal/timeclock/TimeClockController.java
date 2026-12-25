package vn.mep.hr.internal.timeclock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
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

/** Máy chấm công ({@code /api/time-clocks}); quyền kiểm ở {@link TimeClockService}. */
@RestController
@Profile("api")
@RequestMapping("/api/time-clocks")
public class TimeClockController {

    private final TimeClockService service;

    TimeClockController(TimeClockService service) {
        this.service = service;
    }

    @GetMapping
    public List<TimeClockView> list() {
        return service.list().stream().map(TimeClockController::view).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TimeClockView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<TimeClockView> create(@Valid @RequestBody TimeClockCreateRequest request) {
        TimeClock clock = service.create(request.code().strip(), request.name().strip(), request.location());
        return ResponseEntity.created(URI.create("/api/time-clocks/" + clock.requireId()))
                .eTag(ETags.of(clock))
                .body(view(clock));
    }

    @PutMapping("/{id}")
    public ResponseEntity<TimeClockView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody TimeClockUpdateRequest request) {
        return withETag(service.update(
                id, ETags.parseIfMatch(ifMatch), request.name().strip(), request.location(), request.status()));
    }

    /** {@code PUT} vì phản hồi của {@code POST} nằm lại 24 giờ trong bảng chống gửi trùng, mà khóa chỉ được hiện một lần. */
    @PutMapping("/{id}/key")
    public ResponseEntity<TimeClockKeyView> issueKey(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        TimeClockService.IssuedKey issued = service.issueKey(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.ok()
                .eTag(ETags.of(issued.clock()))
                .cacheControl(CacheControl.noStore())
                .body(new TimeClockKeyView(issued.key()));
    }

    private static ResponseEntity<TimeClockView> withETag(TimeClock clock) {
        return ResponseEntity.ok().eTag(ETags.of(clock)).body(view(clock));
    }

    private static TimeClockView view(TimeClock clock) {
        return new TimeClockView(
                clock.requireId(),
                clock.getCode(),
                clock.getName(),
                clock.getLocation(),
                clock.getStatus(),
                clock.getKeyIssuedAt(),
                clock.getLastReceivedAt(),
                clock.getRejectedPunches(),
                clock.getLastRejectedAt(),
                Objects.requireNonNull(clock.getVersion(), "version"));
    }

    public record TimeClockCreateRequest(
            @NotBlank @Size(max = 50) String code,
            @NotBlank @Size(max = 200) String name,
            @Nullable @Size(max = 200) String location) {}

    public record TimeClockUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Nullable @Size(max = 200) String location,
            @NotNull TimeClockStatus status) {}

    /** Khóa của máy, chỉ hiện ở phản hồi này. */
    public record TimeClockKeyView(String key) {}

    /**
     * {@code keyIssuedAt} trống là máy chưa có khóa nên chưa tự gửi được; {@code rejectedPunches} là tổng số lượt máy gửi mà không nhận,
     * thường vì đồng hồ của máy sai.
     */
    public record TimeClockView(
            UUID id,
            String code,
            String name,
            @Nullable String location,
            TimeClockStatus status,
            @Nullable Instant keyIssuedAt,
            @Nullable Instant lastReceivedAt,
            long rejectedPunches,
            @Nullable Instant lastRejectedAt,
            long version) {}
}
