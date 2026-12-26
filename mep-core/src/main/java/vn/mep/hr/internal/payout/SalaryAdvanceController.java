package vn.mep.hr.internal.payout;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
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
import vn.mep.hr.PayMethod;
import vn.mep.hr.PayableKind;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Tạm ứng lương ({@code /api/salary-advances}, ADR 0059). Quyền kiểm ở {@link SalaryAdvanceService} và {@link PayeeLists}. */
@RestController
@Profile("api")
@RequestMapping(SalaryAdvanceController.BASE_PATH)
public class SalaryAdvanceController {

    static final String BASE_PATH = "/api/salary-advances";

    private final SalaryAdvanceService service;
    private final PayeeLists payees;

    SalaryAdvanceController(SalaryAdvanceService service, PayeeLists payees) {
        this.service = service;
        this.payees = payees;
    }

    @GetMapping
    public PageResult<SalaryAdvanceView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, orgUnitId, status, pageQuery.toPageable()))
                .map(SalaryAdvanceController::view);
    }

    @PostMapping
    public ResponseEntity<SalaryAdvanceView> create(@Valid @RequestBody SalaryAdvanceWriteRequest request) {
        SalaryAdvance advance = service.create(header(request), lines(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + advance.requireId()))
                .eTag(ETags.of(advance))
                .body(view(advance));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SalaryAdvanceView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Thay phần đầu và cả bộ dòng của bản nháp. */
    @PutMapping("/{id}")
    public ResponseEntity<SalaryAdvanceView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalaryAdvanceWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), header(request), lines(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<SalaryAdvanceView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable SalaryAdvanceCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<SalaryAdvanceView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalaryAdvanceApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<SalaryAdvanceView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalaryAdvanceCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Hủy tạm ứng đã duyệt mà chưa chi. */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<SalaryAdvanceView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalaryAdvanceCancelRequest request) {
        return withETag(service.cancel(id, ETags.parseIfMatch(ifMatch), request.reason()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    /** Danh sách người nhận, Excel. */
    @GetMapping("/{id}/payees")
    public ResponseEntity<byte[]> payees(@PathVariable UUID id) {
        return PayeeXlsxWriter.response(payees.of(PayableKind.SALARY_ADVANCE, id), "tam-ung-luong.xlsx");
    }

    private static SalaryAdvance.Header header(SalaryAdvanceWriteRequest request) {
        String note = request.note();
        return new SalaryAdvance.Header(
                request.orgUnitId(),
                request.docDate(),
                request.method(),
                note == null || note.isBlank() ? null : note.strip());
    }

    private static List<SalaryAdvanceLine.Content> lines(SalaryAdvanceWriteRequest request) {
        return request.lines().stream()
                .map(line -> new SalaryAdvanceLine.Content(line.employeeId(), line.amount(), line.note()))
                .toList();
    }

    private static ResponseEntity<SalaryAdvanceView> withETag(SalaryAdvance advance) {
        return ResponseEntity.ok().eTag(ETags.of(advance)).body(view(advance));
    }

    private static SalaryAdvanceView view(SalaryAdvance advance) {
        boolean amounts = CurrentUser.current()
                .map(user -> user.hasPermission("hr.salary:read"))
                .orElse(false);
        List<SalaryAdvanceLineView> lines = advance.sortedLines().stream()
                .map(line -> new SalaryAdvanceLineView(
                        line.content().employeeId(),
                        amounts ? line.content().amount() : null,
                        line.content().note(),
                        line.getDeductedPayrollId()))
                .toList();
        return new SalaryAdvanceView(
                advance.requireId(),
                advance.getDocNo(),
                advance.getDocDate(),
                advance.getOrgUnitId(),
                advance.getStatus(),
                advance.getMethod(),
                advance.getNote(),
                lines.size(),
                advance.total(),
                advance.getPaymentId(),
                advance.getPaidOn(),
                advance.getReturnedOn(),
                advance.getCancelledOn(),
                advance.getCancelledBy(),
                advance.getCancelReason(),
                lines,
                Objects.requireNonNull(advance.getVersion(), "version"));
    }

    /** @param orgUnitId pháp nhân */
    public record SalaryAdvanceWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull PayMethod method,
            @Nullable @Size(max = 1000) String note,
            @NotNull @Size(max = 5000) List<@NotNull @Valid SalaryAdvanceLineRequest> lines) {}

    public record SalaryAdvanceLineRequest(
            @NotNull UUID employeeId,
            @NotNull BigDecimal amount,
            @Nullable @Size(max = 500) String note) {}

    public record SalaryAdvanceCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    /** Lý do dài 10–500 ký tự. */
    public record SalaryAdvanceCancelRequest(
            @NotBlank @Size(max = 500) String reason) {}

    public record SalaryAdvanceApproveRequest(
            @Nullable @Size(max = 500) String comment,
            @Nullable @Size(max = 500) String exceptionReason) {}

    /** {@code paymentId} là phiếu chi đang giữ, {@code paidOn} có khi đã chi, {@code returnedOn} khi phiếu chi bị đảo. */
    public record SalaryAdvanceView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            PayMethod method,
            @Nullable String note,
            int headcount,
            BigDecimal total,
            @Nullable UUID paymentId,
            @Nullable LocalDate paidOn,
            @Nullable LocalDate returnedOn,
            @Nullable LocalDate cancelledOn,
            @Nullable UUID cancelledBy,
            @Nullable String cancelReason,
            List<SalaryAdvanceLineView> lines,
            long version) {}

    /** {@code amount} trống khi thiếu quyền xem lương. */
    public record SalaryAdvanceLineView(
            UUID employeeId,
            @Nullable BigDecimal amount,
            @Nullable String note,
            @Nullable UUID deductedPayrollId) {}
}
