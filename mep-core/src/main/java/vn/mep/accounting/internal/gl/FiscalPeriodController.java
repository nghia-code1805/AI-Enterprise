package vn.mep.accounting.internal.gl;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/**
 * Kỳ kế toán (ADR 0032): mở năm tài chính ({@code POST /api/fiscal-years}), xem, khóa và mở lại kỳ
 * ({@code /api/fiscal-periods}). Quyền kiểm ở {@link FiscalPeriodService}; khóa và mở lại cần {@code If-Match}.
 */
@RestController
@Profile("api")
public class FiscalPeriodController {

    private final FiscalPeriodService service;

    FiscalPeriodController(FiscalPeriodService service) {
        this.service = service;
    }

    /** Mở năm tài chính: 201 kèm 12 kỳ đang mở. */
    @PostMapping("/api/fiscal-years")
    public ResponseEntity<List<FiscalPeriodView>> openYear(@Valid @RequestBody FiscalYearOpenRequest request) {
        int year = Objects.requireNonNull(request.year(), "year");
        List<FiscalPeriodView> body = service.openYear(year).stream()
                .map(FiscalPeriodController::view)
                .toList();
        return ResponseEntity.created(URI.create("/api/fiscal-periods?year=" + year))
                .body(body);
    }

    /** Mười hai kỳ của một năm tài chính theo thứ tự tháng (rỗng nếu chưa mở năm đó). */
    @GetMapping("/api/fiscal-periods")
    public List<FiscalPeriodView> list(@RequestParam int year) {
        return service.list(year).stream().map(FiscalPeriodController::view).toList();
    }

    @GetMapping("/api/fiscal-periods/{id}")
    public ResponseEntity<FiscalPeriodView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Khóa kỳ (cần đăng nhập hai lớp); cần {@code If-Match}. */
    @PostMapping("/api/fiscal-periods/{id}/close")
    public ResponseEntity<FiscalPeriodView> close(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.close(id, ETags.parseIfMatch(ifMatch)));
    }

    /** Mở lại kỳ đã khóa (quyền nhạy cảm, cần đăng nhập hai lớp, bắt buộc lý do); cần {@code If-Match}. */
    @PostMapping("/api/fiscal-periods/{id}/reopen")
    public ResponseEntity<FiscalPeriodView> reopen(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody FiscalPeriodReopenRequest request) {
        return withETag(service.reopen(id, ETags.parseIfMatch(ifMatch), request.reason()));
    }

    private static ResponseEntity<FiscalPeriodView> withETag(FiscalPeriod period) {
        return ResponseEntity.ok().eTag(ETags.of(period)).body(view(period));
    }

    private static FiscalPeriodView view(FiscalPeriod period) {
        return new FiscalPeriodView(
                period.requireId(),
                period.getFiscalYear(),
                period.getPeriodNo(),
                period.getStartDate(),
                period.getEndDate(),
                period.getStatus(),
                period.getClosedAt(),
                period.getClosedBy(),
                period.getReopenReason(),
                Objects.requireNonNull(period.getVersion(), "version"));
    }

    public record FiscalYearOpenRequest(@NotNull Integer year) {}

    public record FiscalPeriodReopenRequest(
            @NotBlank @Size(max = 500) String reason) {}

    public record FiscalPeriodView(
            UUID id,
            int fiscalYear,
            int periodNo,
            LocalDate startDate,
            LocalDate endDate,
            FiscalPeriodStatus status,
            @Nullable Instant closedAt,
            @Nullable UUID closedBy,
            @Nullable String reopenReason,
            long version) {}
}
