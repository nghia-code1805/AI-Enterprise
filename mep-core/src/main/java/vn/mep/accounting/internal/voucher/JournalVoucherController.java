package vn.mep.accounting.internal.voucher;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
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
import vn.mep.accounting.internal.gl.ForeignAmount;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Phiếu kế toán ({@code /api/journal-vouchers}, ADR 0032). Quyền kiểm ở {@link JournalVoucherService}; sửa, xóa, duyệt và trả về
 * cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(JournalVoucherController.BASE_PATH)
public class JournalVoucherController {

    static final String BASE_PATH = "/api/journal-vouchers";

    private final JournalVoucherService service;

    JournalVoucherController(JournalVoucherService service) {
        this.service = service;
    }

    /** Phiếu có ngày chứng từ trong {@code [from, to]}, {@code q} tìm trong số chứng từ và diễn giải (không kèm dòng). */
    @GetMapping
    public PageResult<JournalVoucherSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID partnerId,
            @RequestParam(required = false) @Nullable String accountCode,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new JournalVoucherService.Filter(q, status, orgUnitId, partnerId, accountCode),
                        pageQuery.toPageable()))
                .map(JournalVoucherController::summary);
    }

    /** Lập phiếu nháp: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<JournalVoucherView> create(@Valid @RequestBody JournalVoucherWriteRequest request) {
        JournalVoucher voucher = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + voucher.requireId()))
                .eTag(ETags.of(voucher))
                .body(view(voucher));
    }

    @GetMapping("/{id}")
    public ResponseEntity<JournalVoucherView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa phiếu nháp: thay phần đầu và cả bộ dòng. */
    @PutMapping("/{id}")
    public ResponseEntity<JournalVoucherView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody JournalVoucherWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<JournalVoucherView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable JournalVoucherCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì phiếu được cấp số, ghi sổ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<JournalVoucherView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable JournalVoucherApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả phiếu về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<JournalVoucherView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable JournalVoucherCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của phiếu đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<JournalVoucherView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable JournalVoucherReverseRequest request) {
        JournalVoucher reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static JournalVoucherService.VoucherContent content(JournalVoucherWriteRequest request) {
        List<LedgerLine> lines = new ArrayList<>(request.lines().size());
        for (int index = 0; index < request.lines().size(); index++) {
            JournalVoucherLineRequest line = request.lines().get(index);
            lines.add(new LedgerLine(
                    line.accountCode(),
                    line.debit() == null ? BigDecimal.ZERO : line.debit(),
                    line.credit() == null ? BigDecimal.ZERO : line.credit(),
                    line.description(),
                    line.partnerType(),
                    line.partnerId(),
                    line.orgUnitId(),
                    null,
                    foreignOf(index, line),
                    line.productionOrderId()));
        }
        return new JournalVoucherService.VoucherContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                request.description().strip(),
                lines);
    }

    /** Chiều ngoại tệ của dòng: cả ba trường {@code currency}, {@code fxAmount}, {@code fxRate} cùng có hoặc cùng trống. */
    private static @Nullable ForeignAmount foreignOf(int index, JournalVoucherLineRequest line) {
        String currency = line.currency();
        BigDecimal amount = line.fxAmount();
        BigDecimal rate = line.fxRate();
        if (currency == null && amount == null && rate == null) {
            return null;
        }
        if (currency == null || amount == null || rate == null) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Dòng ngoại tệ cần đủ mã ngoại tệ, số ngoại tệ và tỷ giá, hoặc bỏ trống cả ba.",
                    List.of(new FieldViolation(
                            "lines[" + index + "].currency", "Thiếu một trong currency, fxAmount, fxRate.")));
        }
        return new ForeignAmount(currency, amount, rate);
    }

    private static ResponseEntity<JournalVoucherView> withETag(JournalVoucher voucher) {
        return ResponseEntity.ok().eTag(ETags.of(voucher)).body(view(voucher));
    }

    private static JournalVoucherSummaryView summary(JournalVoucherService.Listed listed) {
        JournalVoucher voucher = listed.voucher();
        return new JournalVoucherSummaryView(
                voucher.requireId(),
                voucher.getDocNo(),
                voucher.getDocDate(),
                voucher.getOrgUnitId(),
                voucher.getStatus(),
                voucher.getDescription(),
                listed.totalDebit(),
                voucher.getReversalOfId(),
                voucher.getReversedById(),
                Objects.requireNonNull(voucher.getVersion(), "version"));
    }

    private static JournalVoucherView view(JournalVoucher voucher) {
        return new JournalVoucherView(
                voucher.requireId(),
                voucher.getDocNo(),
                voucher.getDocDate(),
                voucher.getOrgUnitId(),
                voucher.getStatus(),
                voucher.getDescription(),
                voucher.getReversalOfId(),
                voucher.getReversedById(),
                voucher.totalDebit(),
                voucher.sortedLines().stream()
                        .map(line -> new JournalVoucherLineView(
                                line.getLineNo(),
                                line.getAccountCode(),
                                line.getDebit(),
                                line.getCredit(),
                                line.getDescription(),
                                line.getPartnerType(),
                                line.getPartnerId(),
                                line.getOrgUnitId(),
                                line.getCurrency(),
                                line.getFxAmount(),
                                line.getFxRate(),
                                line.getProductionOrderId()))
                        .toList(),
                Objects.requireNonNull(voucher.getVersion(), "version"));
    }

    /** Thân của lập và sửa phiếu nháp. */
    public record JournalVoucherWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 500) List<@NotNull @Valid JournalVoucherLineRequest> lines) {}

    /**
     * Một dòng: đúng một trong {@code debit}, {@code credit} lớn hơn 0 (bỏ trống là 0), là số VND. Dòng ngoại tệ (ADR 0041) khai
     * thêm {@code currency}, {@code fxAmount}, {@code fxRate} sao cho VND = làm tròn (fxAmount × fxRate).
     * {@code productionOrderId} là lệnh sản xuất chịu chi phí, chỉ cho 154, 621, 622, 627 và bắt buộc với 621.
     */
    public record JournalVoucherLineRequest(
            @NotBlank @Size(max = 20) String accountCode,
            @Nullable BigDecimal debit,
            @Nullable BigDecimal credit,
            @Nullable @Size(max = 1000) String description,
            @Nullable PartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable UUID orgUnitId,
            @Nullable @Pattern(regexp = "[A-Z]{3}") String currency,
            @Nullable @Digits(integer = 16, fraction = 10) BigDecimal fxAmount,
            @Nullable @Digits(integer = 15, fraction = 10) BigDecimal fxRate,
            @Nullable UUID productionOrderId) {}

    /** Ý kiến của người trình hoặc người trả về. */
    public record JournalVoucherCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record JournalVoucherApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày và diễn giải của phiếu đảo (mặc định hôm nay và "Đảo phiếu …"). */
    public record JournalVoucherReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description) {}

    public record JournalVoucherSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            String description,
            BigDecimal totalDebit,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}

    public record JournalVoucherLineView(
            int lineNo,
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description,
            @Nullable PartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable UUID orgUnitId,
            @Nullable String currency,
            @Nullable BigDecimal fxAmount,
            @Nullable BigDecimal fxRate,
            @Nullable UUID productionOrderId) {}

    public record JournalVoucherView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            String description,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            BigDecimal totalDebit,
            List<JournalVoucherLineView> lines,
            long version) {}
}
