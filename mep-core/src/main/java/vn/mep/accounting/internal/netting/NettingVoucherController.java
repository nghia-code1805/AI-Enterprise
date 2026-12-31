package vn.mep.accounting.internal.netting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.openitem.OpenItemBook.Part;
import vn.mep.accounting.internal.openitem.OpenItemSourceView;
import vn.mep.accounting.internal.openitem.OpenItemSources;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Chứng từ bù trừ công nợ ACC-NET ({@code /api/netting-vouchers}, ADR 0034). Quyền kiểm ở {@link NettingVoucherService}; sửa,
 * xóa, duyệt và trả về cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(NettingVoucherController.BASE_PATH)
public class NettingVoucherController {

    static final String BASE_PATH = "/api/netting-vouchers";

    private final NettingVoucherService service;
    private final OpenItemSources openItems;

    NettingVoucherController(NettingVoucherService service, OpenItemSources openItems) {
        this.service = service;
        this.openItems = openItems;
    }

    /** Chứng từ có ngày trong {@code [from, to]}, {@code q} tìm trong số chứng từ và diễn giải (không kèm dòng). */
    @GetMapping
    public PageResult<NettingVoucherSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID supplierId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new NettingVoucherService.Filter(q, status, orgUnitId, customerId, supplierId),
                        pageQuery.toPageable()))
                .map(NettingVoucherController::summary);
    }

    /** Lập chứng từ nháp: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<NettingVoucherView> create(@Valid @RequestBody NettingVoucherWriteRequest request) {
        NettingVoucher voucher = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + voucher.requireId()))
                .eTag(ETags.of(voucher))
                .body(view(voucher));
    }

    @GetMapping("/{id}")
    public ResponseEntity<NettingVoucherView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa chứng từ nháp: thay phần đầu và cả bộ dòng. */
    @PutMapping("/{id}")
    public ResponseEntity<NettingVoucherView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody NettingVoucherWriteRequest request) {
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
    public ResponseEntity<NettingVoucherView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable NettingVoucherCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì chứng từ được cấp số, ghi sổ, khớp công nợ và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<NettingVoucherView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable NettingVoucherApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả chứng từ về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<NettingVoucherView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable NettingVoucherCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<NettingVoucherView> reverse(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable NettingVoucherReverseRequest request) {
        NettingVoucher reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.description());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + reversal.requireId()))
                .eTag(ETags.of(reversal))
                .body(view(reversal));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static NettingVoucherService.VoucherContent content(NettingVoucherWriteRequest request) {
        return new NettingVoucherService.VoucherContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.customerId(), "customerId"),
                Objects.requireNonNull(request.supplierId(), "supplierId"),
                request.minutesNo().strip(),
                Objects.requireNonNull(request.minutesDate(), "minutesDate"),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new Part(
                                Objects.requireNonNull(line.openItemId(), "openItemId"),
                                Objects.requireNonNull(line.amount(), "amount")))
                        .toList());
    }

    private ResponseEntity<NettingVoucherView> withETag(NettingVoucher voucher) {
        return ResponseEntity.ok().eTag(ETags.of(voucher)).body(view(voucher));
    }

    private static NettingVoucherSummaryView summary(NettingVoucher voucher) {
        return new NettingVoucherSummaryView(
                voucher.requireId(),
                voucher.getDocNo(),
                voucher.getDocDate(),
                voucher.getOrgUnitId(),
                voucher.getStatus(),
                voucher.getCustomerId(),
                voucher.getSupplierId(),
                voucher.getAmount(),
                voucher.getDescription(),
                voucher.getReversalOfId(),
                voucher.getReversedById(),
                Objects.requireNonNull(voucher.getVersion(), "version"));
    }

    private NettingVoucherView view(NettingVoucher voucher) {
        Map<UUID, OpenItemSourceView> sources = openItems.of(voucher.sortedLines().stream()
                .map(NettingVoucherLine::getOpenItemId)
                .toList());
        return new NettingVoucherView(
                voucher.requireId(),
                voucher.getDocNo(),
                voucher.getDocDate(),
                voucher.getOrgUnitId(),
                voucher.getStatus(),
                voucher.getCustomerId(),
                voucher.getSupplierId(),
                voucher.getMinutesNo(),
                voucher.getMinutesDate(),
                voucher.getAmount(),
                voucher.getDescription(),
                voucher.getReversalOfId(),
                voucher.getReversedById(),
                voucher.sortedLines().stream()
                        .map(line -> new NettingVoucherLineView(
                                line.getLineNo(),
                                line.getOpenItemId(),
                                line.getPartnerType(),
                                line.getAccountCode(),
                                line.getAmount(),
                                Objects.requireNonNull(sources.get(line.getOpenItemId()), "openItem")))
                        .toList(),
                Objects.requireNonNull(voucher.getVersion(), "version"));
    }

    /** Thân của lập và sửa chứng từ nháp. */
    public record NettingVoucherWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID customerId,
            @NotNull UUID supplierId,
            @NotBlank @Size(max = 50) String minutesNo,
            @NotNull LocalDate minutesDate,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid NettingVoucherLineRequest> lines) {}

    /** Một dòng: khoản mở (phải thu của khách hàng hoặc phải trả của nhà cung cấp) và số bù trừ. */
    public record NettingVoucherLineRequest(
            @NotNull UUID openItemId, @NotNull BigDecimal amount) {}

    public record NettingVoucherCommentRequest(@Nullable String comment) {}

    /** Ý kiến của người duyệt, kèm lý do xin ngoại lệ tách nhiệm của Giám đốc (ADR 0022) nếu có. */
    public record NettingVoucherApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Ngày và diễn giải của phiếu đảo (mặc định hôm nay và "Đảo chứng từ bù trừ …"). */
    public record NettingVoucherReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description) {}

    public record NettingVoucherSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            UUID supplierId,
            BigDecimal amount,
            String description,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}

    public record NettingVoucherLineView(
            int lineNo,
            UUID openItemId,
            PartnerType partnerType,
            String accountCode,
            BigDecimal amount,
            OpenItemSourceView openItem) {}

    public record NettingVoucherView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            UUID supplierId,
            String minutesNo,
            LocalDate minutesDate,
            BigDecimal amount,
            String description,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            List<NettingVoucherLineView> lines,
            long version) {}
}
