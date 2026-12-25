package vn.mep.hr.internal.payroll;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Bảng lương tháng ({@code /api/payrolls}, ADR 0058); tháng ghi bằng một ngày bất kỳ của tháng. Quyền kiểm ở {@link PayrollService} và
 * {@link PayslipQueries}.
 */
@RestController
@Profile("api")
@RequestMapping(PayrollController.BASE_PATH)
public class PayrollController {

    static final String BASE_PATH = "/api/payrolls";

    private final PayrollService service;
    private final PayslipQueries payslips;

    PayrollController(PayrollService service, PayslipQueries payslips) {
        this.service = service;
        this.payslips = payslips;
    }

    /** Bảng lương có tháng trong khoảng tháng của {@code from} đến tháng của {@code to}. */
    @GetMapping
    public PageResult<PayrollView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"payMonth", "docNo", "createdAt"},
                            defaultSort = "payMonth,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        YearMonth.from(from), YearMonth.from(to), orgUnitId, status, pageQuery.toPageable()))
                .map(PayrollController::view);
    }

    @PostMapping
    public ResponseEntity<PayrollView> create(@Valid @RequestBody PayrollCreateRequest request) {
        Payroll payroll = service.create(
                request.orgUnitId(),
                YearMonth.from(request.payMonth()),
                request.payDate(),
                blankToNull(request.note()));
        return ResponseEntity.created(location(payroll)).eTag(ETags.of(payroll)).body(view(payroll));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PayrollView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<PayrollView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PayrollUpdateRequest request) {
        return withETag(
                service.update(id, ETags.parseIfMatch(ifMatch), request.payDate(), blankToNull(request.note())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    /** Số nhập tay của tháng: thưởng, khấu trừ, truy lĩnh, và người được đổi việc đóng bảo hiểm. */
    @GetMapping("/{id}/inputs")
    public ResponseEntity<PayrollEntriesView> inputs(@PathVariable UUID id) {
        PayrollService.Entries entries = service.entries(id);
        return ResponseEntity.ok()
                .eTag(ETags.of(entries.payroll()))
                .body(new PayrollEntriesView(
                        entries.inputs().stream()
                                .map(input -> new PayrollInputItem(
                                        input.employeeId(), input.componentCode(), input.amount(), input.note()))
                                .toList(),
                        entries.overrides().stream()
                                .map(override -> new PayrollOverrideItem(
                                        override.employeeId(),
                                        override.contribute(),
                                        override.deferAdvance(),
                                        override.reason()))
                                .toList()));
    }

    /** Thay cả bộ số nhập. */
    @PutMapping("/{id}/inputs")
    public ResponseEntity<PayrollView> replaceInputs(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PayrollInputsRequest request) {
        return withETag(service.replaceInputs(
                id,
                ETags.parseIfMatch(ifMatch),
                request.inputs().stream()
                        .map(input -> new PayrollInput.Content(
                                input.employeeId(),
                                input.componentCode().strip().toUpperCase(Locale.ROOT),
                                input.amount(),
                                blankToNull(input.note())))
                        .toList()));
    }

    /** Thay cả bộ người được đổi việc đóng bảo hiểm hoặc hoãn trừ tạm ứng trong tháng. */
    @PutMapping("/{id}/overrides")
    public ResponseEntity<PayrollView> replaceOverrides(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PayrollOverridesRequest request) {
        return withETag(service.replaceOverrides(
                id,
                ETags.parseIfMatch(ifMatch),
                request.overrides().stream()
                        .map(override -> new PayrollOverride.Content(
                                override.employeeId(),
                                override.contribute(),
                                Boolean.TRUE.equals(override.deferAdvance()),
                                override.reason().strip()))
                        .toList()));
    }

    /** Yêu cầu tính: 202, core-worker tính rồi {@code calcStatus} thành {@code DONE}. */
    @PostMapping("/{id}/calculate")
    public ResponseEntity<PayrollView> calculate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        Payroll payroll = service.calculate(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.accepted()
                .location(location(payroll))
                .eTag(ETags.of(payroll))
                .body(view(payroll));
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<PayrollView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable PayrollCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; cần đăng nhập hai lớp. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<PayrollView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PayrollApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<PayrollView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PayrollCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp cùng tháng: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<PayrollView> reverse(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable PayrollReverseRequest request) {
        Payroll reversal = service.reverse(id, request == null ? null : blankToNull(request.note()));
        return ResponseEntity.created(location(reversal))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    /** Vấn đề của lần tính gần nhất, không nêu số tiền. */
    @GetMapping("/{id}/issues")
    public List<PayslipQueries.PayrollIssueView> issues(@PathVariable UUID id) {
        return payslips.issues(id);
    }

    @GetMapping("/{id}/payslips")
    public PageResult<PayslipQueries.PayslipView> payslips(
            @PathVariable UUID id,
            @SortableBy(value = "employeeCode", defaultSort = "employeeCode,asc") PageQuery pageQuery) {
        return payslips.page(id, pageQuery);
    }

    @GetMapping("/{id}/payslips/{payslipId}")
    public PayslipQueries.PayslipDetailView payslip(@PathVariable UUID id, @PathVariable UUID payslipId) {
        return payslips.detail(id, payslipId);
    }

    /** Phiếu lương PDF của một người. */
    @GetMapping("/{id}/payslips/{payslipId}/pdf")
    public ResponseEntity<byte[]> payslipPdf(@PathVariable UUID id, @PathVariable UUID payslipId) {
        PayslipQueries.PrintedSlip slip = payslips.printed(id, payslipId);
        return file(
                PayslipPdfWriter.write(slip),
                PayslipPdfWriter.CONTENT_TYPE,
                "phieu-luong-" + slip.head().month() + "-"
                        + slip.detail().payslip().employeeCode() + ".pdf");
    }

    /** Bảng kê Excel của cả bảng lương. */
    @GetMapping("/{id}/exports/{kind}")
    public ResponseEntity<byte[]> export(@PathVariable UUID id, @PathVariable PayrollExportKind kind) {
        PayslipQueries.Export export = payslips.export(id);
        return file(
                PayrollXlsxWriter.write(export, kind),
                PayrollXlsxWriter.CONTENT_TYPE,
                kind.fileName() + "-" + export.head().month() + ".xlsx");
    }

    private static ResponseEntity<byte[]> file(byte[] body, String type, String name) {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(name, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(MediaType.parseMediaType(type))
                .body(body);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static URI location(Payroll payroll) {
        return URI.create(BASE_PATH + "/" + payroll.requireId());
    }

    private static ResponseEntity<PayrollView> withETag(Payroll payroll) {
        return ResponseEntity.ok().eTag(ETags.of(payroll)).body(view(payroll));
    }

    private static PayrollView view(Payroll payroll) {
        PayrollTotals result = payroll.getResult();
        return new PayrollView(
                payroll.requireId(),
                payroll.getDocNo(),
                payroll.getOrgUnitId(),
                payroll.getMonth().atDay(1),
                payroll.getPayDate(),
                payroll.getStatus(),
                payroll.getNote(),
                payroll.getReversalOfId(),
                payroll.getCalcStatus(),
                payroll.getCalcRequestedAt(),
                result.getCalculatedAt(),
                result.getHeadcount(),
                result.getErrorCount(),
                result.getGross(),
                result.getEmployeeInsurance(),
                result.getIncomeTax(),
                result.getOtherDeductions(),
                result.getNet(),
                result.getEmployerCost(),
                Objects.requireNonNull(payroll.getVersion(), "version"));
    }

    /** {@code payDate} trống là mùng 5 tháng sau. */
    public record PayrollCreateRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate payMonth,
            @Nullable LocalDate payDate,
            @Nullable @Size(max = 1000) String note) {}

    public record PayrollUpdateRequest(
            @NotNull LocalDate payDate,
            @Nullable @Size(max = 1000) String note) {}

    public record PayrollInputsRequest(
            @NotNull @Size(max = 20000) List<@NotNull @Valid PayrollInputItem> inputs) {}

    /** {@code componentCode} là khoản lương nhập hằng tháng, hoặc {@code ADJUSTMENT} (truy lĩnh, âm là truy thu). */
    public record PayrollInputItem(
            @NotNull UUID employeeId,
            @NotBlank @Size(max = 40) String componentCode,
            @NotNull BigDecimal amount,
            @Nullable @Size(max = 500) String note) {}

    public record PayrollOverridesRequest(
            @NotNull @Size(max = 10000) List<@NotNull @Valid PayrollOverrideItem> overrides) {}

    /**
     * {@code contribute} là có đóng bảo hiểm trong tháng hay không, thay cho cách đếm ngày không hưởng lương; {@code deferAdvance} là chưa trừ tạm ứng
     * ở tháng này. Cần ít nhất một trong hai.
     */
    public record PayrollOverrideItem(
            @NotNull UUID employeeId,
            @Nullable Boolean contribute,
            @Nullable Boolean deferAdvance,
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    public record PayrollEntriesView(List<PayrollInputItem> inputs, List<PayrollOverrideItem> overrides) {}

    public record PayrollCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record PayrollApproveRequest(
            @Nullable @Size(max = 500) String comment,
            @Nullable @Size(max = 500) String exceptionReason) {}

    public record PayrollReverseRequest(
            @Nullable @Size(max = 1000) String note) {}

    /** Số tổng là của lần tính gần nhất đã xong; {@code calcStatus} là {@code REQUESTED} thì số đang hiện là của lần trước. */
    public record PayrollView(
            UUID id,
            @Nullable String docNo,
            UUID orgUnitId,
            LocalDate payMonth,
            LocalDate payDate,
            DocumentStatus status,
            @Nullable String note,
            @Nullable UUID reversalOfId,
            Payroll.CalcStatus calcStatus,
            @Nullable Instant calcRequestedAt,
            @Nullable Instant calculatedAt,
            int headcount,
            int errorCount,
            BigDecimal gross,
            BigDecimal employeeInsurance,
            BigDecimal incomeTax,
            BigDecimal otherDeductions,
            BigDecimal net,
            BigDecimal employerCost,
            long version) {}
}
