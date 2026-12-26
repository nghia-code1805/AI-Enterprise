package vn.mep.manufacturing.internal.station;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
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

/** Dòng việc ở trạm cho quản đốc ({@code /api/station-entries}, ADR 0066); quyền kiểm ở {@link StationEntryService}. */
@RestController
@Profile("api")
@RequestMapping(StationEntryController.BASE_PATH)
public class StationEntryController {

    static final String BASE_PATH = "/api/station-entries";

    private final StationEntryService service;
    private final StationLabels labels;

    StationEntryController(StationEntryService service, StationLabels labels) {
        this.service = service;
        this.labels = labels;
    }

    /** {@code unreported}: chưa vào phiếu báo nào. {@code unfinished}: đang mở. */
    @GetMapping
    public PageResult<StationEntryDetailView> list(
            @RequestParam UUID orgUnitId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String shift,
            @RequestParam(defaultValue = "false") boolean unreported,
            @RequestParam(defaultValue = "false") boolean unfinished,
            @SortableBy(
                            value = {"startedAt", "workDate"},
                            defaultSort = "startedAt,asc")
                    PageQuery pageQuery) {
        Page<StationEntry> page = service.page(
                new StationEntryService.Filter(orgUnitId, from, to, shift, unreported, unfinished),
                pageQuery.toPageable());
        StationLabels.Labels names = labels.of(page.getContent());
        return PageResult.of(page).map(entry -> view(entry, names));
    }

    @GetMapping("/{id}")
    public ResponseEntity<StationEntryDetailView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Bổ sung một dòng khi trạm hỏng. */
    @PostMapping
    public ResponseEntity<StationEntryDetailView> add(@Valid @RequestBody StationEntryAddRequest request) {
        StationEntry entry = service.add(
                new StationEntryService.Addition(
                        request.employeeId(),
                        request.operationId(),
                        request.equipmentId(),
                        new StationEntryService.Correction(
                                request.startedAt(),
                                request.finishedAt(),
                                request.goodQuantity(),
                                request.rejectedQuantity())),
                request.reason().strip());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + entry.requireId()))
                .eTag(ETags.of(entry))
                .body(view(entry, labels.of(List.of(entry))));
    }

    /** Sửa giờ và số lượng, hoặc kết thúc hộ việc bỏ quên. */
    @PutMapping("/{id}")
    public ResponseEntity<StationEntryDetailView> correct(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StationEntryChangeRequest request) {
        return withETag(service.correct(
                id,
                ETags.parseIfMatch(ifMatch),
                new StationEntryService.Correction(
                        request.startedAt(), request.finishedAt(), request.goodQuantity(), request.rejectedQuantity()),
                request.reason().strip()));
    }

    /** Loại dòng sai: ở lại để tra cứu, không vào phiếu báo. */
    @PostMapping("/{id}/void")
    public ResponseEntity<StationEntryDetailView> discard(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StationEntryVoidRequest request) {
        return withETag(service.discard(
                id, ETags.parseIfMatch(ifMatch), request.reason().strip()));
    }

    private ResponseEntity<StationEntryDetailView> withETag(StationEntry entry) {
        return ResponseEntity.ok().eTag(ETags.of(entry)).body(view(entry, labels.of(List.of(entry))));
    }

    static StationEntryDetailView view(StationEntry entry, StationLabels.Labels names) {
        StationLabels.OperationLabel operation = names.operation(entry.getOperationId());
        Instant workerStartedAt = entry.getWorkerStartedAt();
        UUID changedBy = entry.getChangedBy();
        return new StationEntryDetailView(
                entry.requireId(),
                entry.getStationId(),
                entry.getEmployeeId(),
                names.employeeCode(entry.getEmployeeId()),
                names.fullName(entry.getEmployeeId()),
                entry.getOperationId(),
                operation.orderNo(),
                operation.opNo(),
                operation.name(),
                entry.getEquipmentId(),
                entry.getEquipmentCode(),
                entry.getWorkDate(),
                entry.getShiftCode(),
                entry.getStartedAt(),
                entry.getFinishedAt(),
                entry.getGoodQuantity(),
                entry.getRejectedQuantity(),
                workerStartedAt == null
                        ? null
                        : new StationWorkerValuesView(
                                workerStartedAt,
                                entry.getWorkerFinishedAt(),
                                Objects.requireNonNull(entry.getWorkerGoodQuantity()),
                                Objects.requireNonNull(entry.getWorkerRejectedQuantity())),
                entry.getChangeReason(),
                changedBy,
                changedBy == null ? null : names.editors().get(changedBy),
                entry.isVoided(),
                entry.getOperationReportId(),
                Objects.requireNonNull(entry.getVersion(), "version"));
    }

    /** {@code equipmentId} bắt buộc khi trung tâm có khai máy. */
    public record StationEntryAddRequest(
            @NotNull UUID employeeId,
            @NotNull UUID operationId,
            @Nullable UUID equipmentId,
            @NotNull Instant startedAt,
            @NotNull Instant finishedAt,

            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal goodQuantity,

            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal rejectedQuantity,

            @NotNull @Size(min = 10, max = 500) String reason) {}

    public record StationEntryChangeRequest(
            @NotNull Instant startedAt,
            @NotNull Instant finishedAt,

            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal goodQuantity,

            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal rejectedQuantity,

            @NotNull @Size(min = 10, max = 500) String reason) {}

    public record StationEntryVoidRequest(
            @NotNull @Size(min = 10, max = 500) String reason) {}

    /** Số công nhân đã bấm trước khi quản đốc sửa. */
    public record StationWorkerValuesView(
            Instant startedAt, @Nullable Instant finishedAt, BigDecimal goodQuantity, BigDecimal rejectedQuantity) {}

    /**
     * {@code stationId} trống là dòng quản đốc bổ sung; {@code worker} trống khi giờ và số lượng còn nguyên như công nhân bấm; {@code
     * operationReportId} là phiếu báo của lần gom gần nhất.
     */
    public record StationEntryDetailView(
            UUID id,
            @Nullable UUID stationId,
            UUID employeeId,
            String employeeCode,
            String fullName,
            UUID operationId,
            @Nullable String orderNo,
            int opNo,
            String operationName,
            @Nullable UUID equipmentId,
            @Nullable String equipmentCode,
            LocalDate workDate,
            String shiftCode,
            Instant startedAt,
            @Nullable Instant finishedAt,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity,
            @Nullable StationWorkerValuesView worker,
            @Nullable String changeReason,
            @Nullable UUID changedBy,
            @Nullable String changedByName,
            boolean voided,
            @Nullable UUID operationReportId,
            long version) {}
}
