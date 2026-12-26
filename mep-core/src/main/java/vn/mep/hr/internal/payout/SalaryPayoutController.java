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
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.hr.PayMethod;
import vn.mep.hr.PayableKind;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Đợt chi lương ({@code /api/salary-payouts}, ADR 0059). Quyền kiểm ở {@link SalaryPayoutService} và {@link PayeeLists}. */
@RestController
@Profile("api")
@RequestMapping(SalaryPayoutController.BASE_PATH)
public class SalaryPayoutController {

    static final String BASE_PATH = "/api/salary-payouts";

    private final SalaryPayoutService service;
    private final PayeeLists payees;

    SalaryPayoutController(SalaryPayoutService service, PayeeLists payees) {
        this.service = service;
        this.payees = payees;
    }

    @GetMapping
    public PageResult<SalaryPayoutSummaryView> list(
            @RequestParam(required = false) @Nullable UUID payrollId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) SalaryPayout.@Nullable PayoutStatus status,
            @SortableBy(value = "createdAt", defaultSort = "createdAt,desc") PageQuery pageQuery) {
        return PageResult.of(service.page(payrollId, orgUnitId, status, pageQuery.toPageable()))
                .map(SalaryPayoutController::summary);
    }

    @PostMapping
    public ResponseEntity<SalaryPayoutView> create(@Valid @RequestBody SalaryPayoutCreateRequest request) {
        String note = request.note();
        SalaryPayout payout = service.create(
                request.payrollId(),
                request.method(),
                request.employeeIds(),
                note == null || note.isBlank() ? null : note.strip());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + payout.requireId()))
                .eTag(ETags.of(payout))
                .body(view(payout));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SalaryPayoutView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<SalaryPayoutView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.cancel(id, ETags.parseIfMatch(ifMatch)));
    }

    /** Ngân hàng trả lại tiền của một người. */
    @PostMapping("/{id}/lines/{lineId}/return")
    public ResponseEntity<SalaryPayoutView> markReturned(
            @PathVariable UUID id,
            @PathVariable UUID lineId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalaryPayoutReturnRequest request) {
        return withETag(service.markReturned(
                id,
                lineId,
                ETags.parseIfMatch(ifMatch),
                request.returnedOn(),
                request.reason().strip()));
    }

    /** Danh sách người nhận, Excel. */
    @GetMapping("/{id}/payees")
    public ResponseEntity<byte[]> payees(@PathVariable UUID id) {
        return PayeeXlsxWriter.response(payees.of(PayableKind.SALARY, id), "dot-chi-luong.xlsx");
    }

    private static ResponseEntity<SalaryPayoutView> withETag(SalaryPayout payout) {
        return ResponseEntity.ok().eTag(ETags.of(payout)).body(view(payout));
    }

    private static SalaryPayoutSummaryView summary(SalaryPayout payout) {
        return new SalaryPayoutSummaryView(
                payout.requireId(),
                payout.getPayrollId(),
                payout.getOrgUnitId(),
                payout.getMethod(),
                payout.getStatus(),
                payout.getHeadcount(),
                payout.getTotal(),
                payout.getNote(),
                payout.getPaymentId(),
                payout.getPaidOn(),
                Objects.requireNonNull(payout.getVersion(), "version"));
    }

    private static SalaryPayoutView view(SalaryPayout payout) {
        return new SalaryPayoutView(
                summary(payout),
                payout.sortedLines().stream()
                        .map(line -> new SalaryPayoutLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getEmployeeId(),
                                line.getAmount(),
                                line.getStatus(),
                                line.getBankName(),
                                masked(line.getAccountNo()),
                                line.getAccountHolder(),
                                line.getReturnedOn(),
                                line.getReturnReason(),
                                line.isAwaitsReceipt(),
                                line.getReturnDocId()))
                        .toList());
    }

    /** Số đầy đủ chỉ có ở danh sách xuất Excel, cần quyền xem tài khoản nhận lương. */
    private static @Nullable String masked(@Nullable String accountNo) {
        return accountNo == null ? null : "****" + accountNo.substring(Math.max(0, accountNo.length() - 4));
    }

    /** {@code employeeIds} trống là mọi người chưa nằm trong đợt chi nào, theo cách trả. */
    public record SalaryPayoutCreateRequest(
            @NotNull UUID payrollId,
            @NotNull PayMethod method,
            @Nullable @Size(min = 1, max = 5000) List<@NotNull UUID> employeeIds,
            @Nullable @Size(max = 1000) String note) {}

    public record SalaryPayoutReturnRequest(
            @NotNull LocalDate returnedOn,
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    /** {@code paymentId} là phiếu chi đang giữ hoặc đã trả đợt này. */
    public record SalaryPayoutSummaryView(
            UUID id,
            UUID payrollId,
            UUID orgUnitId,
            PayMethod method,
            SalaryPayout.PayoutStatus status,
            int headcount,
            BigDecimal total,
            @Nullable String note,
            @Nullable UUID paymentId,
            @Nullable LocalDate paidOn,
            long version) {}

    public record SalaryPayoutView(SalaryPayoutSummaryView payout, List<SalaryPayoutLineView> lines) {}

    /** {@code returnDocId} là phiếu thu hoàn lương hoặc phiếu chi đảo; {@code awaitsReceipt} mà trống id là còn chờ phiếu thu. */
    public record SalaryPayoutLineView(
            UUID id,
            int lineNo,
            UUID employeeId,
            BigDecimal amount,
            SalaryPayoutLine.PayoutLineStatus status,
            @Nullable String bankName,
            @Nullable String accountNoMasked,
            @Nullable String accountHolder,
            @Nullable LocalDate returnedOn,
            @Nullable String returnReason,
            boolean awaitsReceipt,
            @Nullable UUID returnDocId) {}
}
