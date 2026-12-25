package vn.mep.hr.internal.timeclock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.LocalDate;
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

/** Thẻ chấm công của nhân viên ({@code /api/time-cards}); quyền kiểm ở {@link TimeCardService}. */
@RestController
@Profile("api")
@RequestMapping("/api/time-cards")
public class TimeCardController {

    private final TimeCardService service;

    TimeCardController(TimeCardService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<TimeCardView> list(
            @RequestParam(required = false) @Nullable UUID employeeId,
            @SortableBy(
                            value = {"cardNo", "validFrom", "createdAt"},
                            defaultSort = "cardNo,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(employeeId, pageQuery.toPageable())).map(TimeCardController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<TimeCardView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<TimeCardView> create(@Valid @RequestBody TimeCardCreateRequest request) {
        TimeCard card = service.create(request.cardNo(), request.employeeId(), request.validFrom(), request.validTo());
        return ResponseEntity.created(URI.create("/api/time-cards/" + card.requireId()))
                .eTag(ETags.of(card))
                .body(view(card));
    }

    @PutMapping("/{id}")
    public ResponseEntity<TimeCardView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody TimeCardUpdateRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), request.validFrom(), request.validTo()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<TimeCardView> withETag(TimeCard card) {
        return ResponseEntity.ok().eTag(ETags.of(card)).body(view(card));
    }

    private static TimeCardView view(TimeCard card) {
        return new TimeCardView(
                card.requireId(),
                card.getCardNo(),
                card.getEmployeeId(),
                card.getValidFrom(),
                card.getValidTo(),
                Objects.requireNonNull(card.getVersion(), "version"));
    }

    /** {@code validTo} là ngày cuối còn dùng thẻ; trống là chưa đóng. */
    public record TimeCardCreateRequest(
            @NotBlank @Size(max = 50) String cardNo,
            @NotNull UUID employeeId,
            @NotNull LocalDate validFrom,
            @Nullable LocalDate validTo) {}

    public record TimeCardUpdateRequest(
            @NotNull LocalDate validFrom, @Nullable LocalDate validTo) {}

    public record TimeCardView(
            UUID id,
            String cardNo,
            UUID employeeId,
            LocalDate validFrom,
            @Nullable LocalDate validTo,
            long version) {}
}
