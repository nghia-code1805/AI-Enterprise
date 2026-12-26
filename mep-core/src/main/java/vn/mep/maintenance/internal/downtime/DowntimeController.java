package vn.mep.maintenance.internal.downtime;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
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

/** Giờ dừng máy ({@code /api/downtimes}); quyền kiểm ở service. */
@RestController
@Profile("api")
@RequestMapping(DowntimeController.BASE_PATH)
public class DowntimeController {

    static final String BASE_PATH = "/api/downtimes";

    private final DowntimeService service;

    DowntimeController(DowntimeService service) {
        this.service = service;
    }

    /** {@code from}, {@code to}: lấy lần dừng có phần nằm trong khoảng ngày này. */
    @GetMapping
    public PageResult<DowntimeView> list(
            @RequestParam(required = false) @Nullable UUID equipmentId,
            @RequestParam(required = false) @Nullable DowntimeReason reason,
            @RequestParam(defaultValue = "false") boolean ongoing,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate to,
            @SortableBy(
                            value = {"startedAt", "createdAt"},
                            defaultSort = "startedAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        new DowntimeService.Filter(equipmentId, reason, ongoing, from, to), pageQuery.toPageable()))
                .map(DowntimeController::view);
    }

    /** Gợi ý giờ mất theo lịch của trung tâm công việc; người ghi vẫn quyết số cuối cùng. */
    @GetMapping("/suggested-lost-hours")
    public LostHoursSuggestion suggestedLostHours(
            @RequestParam UUID equipmentId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return new LostHoursSuggestion(
                service.suggestLostHours(equipmentId, from, to).orElse(null));
    }

    @GetMapping("/{id}")
    public ResponseEntity<DowntimeView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<DowntimeView> create(@Valid @RequestBody DowntimeCreateRequest request) {
        Downtime created =
                service.create(request.equipmentId(), request.content().toContent());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DowntimeView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody DowntimeContentRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), request.toContent()));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<DowntimeView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody DowntimeCancelRequest request) {
        return withETag(
                service.cancel(id, ETags.parseIfMatch(ifMatch), request.reason().strip()));
    }

    private static ResponseEntity<DowntimeView> withETag(Downtime downtime) {
        return ResponseEntity.ok().eTag(ETags.of(downtime)).body(view(downtime));
    }

    private static DowntimeView view(Downtime downtime) {
        return new DowntimeView(
                downtime.requireId(),
                downtime.getEquipmentId(),
                downtime.getOrgUnitId(),
                downtime.getWorkCenterId(),
                downtime.getStartedAt(),
                downtime.getEndedAt(),
                downtime.getExpectedEndAt(),
                downtime.getLostHours(),
                downtime.getReason(),
                downtime.getNote(),
                downtime.getCancelledAt(),
                downtime.getCancelReason(),
                Objects.requireNonNull(downtime.getVersion(), "version"));
    }

    /**
     * Giờ có múi giờ, làm tròn xuống giây. Còn đang dừng thì bỏ trống {@code endedAt} và {@code lostHours}; {@code expectedEndAt} là dự kiến
     * chạy lại, để lịch xưởng tránh máy này.
     */
    public record DowntimeContentRequest(
            @NotNull Instant startedAt,
            @Nullable Instant endedAt,
            @Nullable Instant expectedEndAt,

            @Nullable @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal lostHours,

            @NotNull DowntimeReason reason,
            @Nullable @Size(max = 500) String note) {

        Downtime.Content toContent() {
            Instant end = endedAt;
            Instant expected = expectedEndAt;
            String text = note;
            return new Downtime.Content(
                    startedAt.truncatedTo(ChronoUnit.SECONDS),
                    end == null ? null : end.truncatedTo(ChronoUnit.SECONDS),
                    expected == null ? null : expected.truncatedTo(ChronoUnit.SECONDS),
                    lostHours,
                    reason,
                    text == null || text.isBlank() ? null : text.strip());
        }
    }

    public record DowntimeCreateRequest(
            @NotNull UUID equipmentId, @NotNull @Valid DowntimeContentRequest content) {}

    public record DowntimeCancelRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    /** {@code orgUnitId}, {@code workCenterId}: nơi đặt máy lúc ghi. */
    public record DowntimeView(
            UUID id,
            UUID equipmentId,
            UUID orgUnitId,
            @Nullable UUID workCenterId,
            Instant startedAt,
            @Nullable Instant endedAt,
            @Nullable Instant expectedEndAt,
            @Nullable BigDecimal lostHours,
            DowntimeReason reason,
            @Nullable String note,
            @Nullable Instant cancelledAt,
            @Nullable String cancelReason,
            long version) {}

    /** {@code hours} trống khi thiết bị không thuộc trung tâm công việc nào hoặc trung tâm chưa khai năng lực. */
    public record LostHoursSuggestion(@Nullable BigDecimal hours) {}
}
