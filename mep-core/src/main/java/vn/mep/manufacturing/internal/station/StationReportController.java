package vn.mep.manufacturing.internal.station;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.manufacturing.internal.shopfloor.OperationReportController;
import vn.mep.manufacturing.internal.shopfloor.OperationReportController.OperationReportView;
import vn.mep.manufacturing.internal.station.StationEntryController.StationEntryDetailView;
import vn.mep.platform.kernel.ETags;

/** Gom phiếu báo từ trạm và đối chiếu ({@code /api/operation-reports}, ADR 0066); quyền kiểm ở {@link StationReportService}. */
@RestController
@Profile("api")
@RequestMapping("/api/operation-reports")
public class StationReportController {

    private final StationReportService service;

    StationReportController(StationReportService service) {
        this.service = service;
    }

    /**
     * Gom dòng việc của một ca thành phiếu nháp: 201 khi lập phiếu mới, 200 khi thay hết dòng của phiếu nháp gom lần trước (cần {@code If-Match} của
     * phiếu đó).
     */
    @PostMapping("/from-station")
    public ResponseEntity<OperationReportView> gather(
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StationGatherRequest request) {
        StationReportService.Gathered gathered = service.gather(
                request.orgUnitId(),
                request.docDate(),
                request.shift().strip(),
                ifMatch == null ? null : ETags.parseIfMatch(ifMatch));
        OperationReportView body = OperationReportController.view(gathered.report());
        ResponseEntity.BodyBuilder response = gathered.created()
                ? ResponseEntity.created(URI.create("/api/operation-reports/" + body.id()))
                : ResponseEntity.ok();
        return response.eTag(ETags.of(gathered.report())).body(body);
    }

    /** So phiếu với dòng việc ở trạm; chỉ báo cho người duyệt, không chặn. */
    @GetMapping("/{id}/station-check")
    public StationCheckView check(@PathVariable UUID id) {
        StationReportService.Check check = service.check(id);
        StationLabels.Labels names = check.labels();
        return new StationCheckView(
                check.stationUsed(),
                check.differences().stream()
                        .map(difference -> {
                            StationLabels.OperationLabel operation = names.operation(difference.operationId());
                            return new StationDifferenceView(
                                    difference.employeeId(),
                                    names.employeeCode(difference.employeeId()),
                                    names.fullName(difference.employeeId()),
                                    difference.operationId(),
                                    operation.orderNo(),
                                    operation.opNo(),
                                    operation.name(),
                                    view(difference.report()),
                                    view(difference.station()));
                        })
                        .toList(),
                check.adjusted().stream()
                        .map(entry -> StationEntryController.view(entry, names))
                        .toList(),
                check.unfinished().stream()
                        .map(entry -> StationEntryController.view(entry, names))
                        .toList());
    }

    private static @Nullable StationTotalsView view(StationReportService.@Nullable Totals totals) {
        return totals == null
                ? null
                : new StationTotalsView(totals.laborHours(), totals.machineHours(), totals.good(), totals.rejected());
    }

    /** {@code orgUnitId} là phân xưởng, {@code docDate} là ngày bắt đầu ca, {@code shift} là mã ca. */
    public record StationGatherRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotBlank @Size(max = 20) String shift) {}

    public record StationTotalsView(
            BigDecimal laborHours, BigDecimal machineHours, BigDecimal goodQuantity, BigDecimal rejectedQuantity) {}

    /** {@code report} trống là chỉ có ở trạm; {@code station} trống là chỉ có trên phiếu. */
    public record StationDifferenceView(
            UUID employeeId,
            String employeeCode,
            String fullName,
            UUID operationId,
            @Nullable String orderNo,
            int opNo,
            String operationName,
            @Nullable StationTotalsView report,
            @Nullable StationTotalsView station) {}

    /** {@code stationUsed} là {@code false} khi ca này không có dòng việc nào ở trạm. */
    public record StationCheckView(
            boolean stationUsed,
            List<StationDifferenceView> differences,
            List<StationEntryDetailView> adjusted,
            List<StationEntryDetailView> unfinished) {}
}
