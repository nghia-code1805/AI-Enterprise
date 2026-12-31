package vn.mep.accounting.internal.openitem;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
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
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Công nợ mở và khớp công nợ ({@code /api/open-items}, {@code /api/open-item-clearings}; ADR 0034). Khoản mở do ghi sổ sinh ra,
 * không tạo hay sửa qua API; khớp tay và hủy lần khớp ở đây. Quyền kiểm ở {@link OpenItemService}.
 */
@RestController
@Profile("api")
public class OpenItemController {

    private final OpenItemService service;
    private final OpenItemSources sources;

    OpenItemController(OpenItemService service, OpenItemSources sources) {
        this.service = service;
        this.sources = sources;
    }

    /** Khoản mở; {@code status=OPEN} là công nợ còn phải thu, phải trả, {@code q} tìm trong số chứng từ gốc. */
    @GetMapping("/api/open-items")
    public PageResult<OpenItemView> listOpenItems(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable PartnerType partnerType,
            @RequestParam(required = false) @Nullable UUID partnerId,
            @RequestParam(required = false) @Nullable String accountCode,
            @RequestParam(required = false) @Nullable ItemSide side,
            @RequestParam(required = false) @Nullable OpenItemStatus status,
            @RequestParam(defaultValue = "false") boolean overdue,
            @SortableBy(
                            value = {"docDate", "dueDate", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery page) {
        return PageResult.of(service.pageItems(
                        new OpenItemService.Filter(q, partnerType, partnerId, accountCode, side, status, overdue),
                        page.toPageable()))
                .map(OpenItemController::itemView);
    }

    /** Công nợ còn mở gom theo đối tác, chia theo tuổi nợ tính tới hôm nay; đối tác quá hạn nhiều nhất đứng trước. */
    @GetMapping("/api/open-items/by-partner")
    public PartnerDebtSummaryView summarizeOpenItems(
            @RequestParam PartnerType partnerType,
            @RequestParam(required = false) @Nullable UUID partnerId,
            @RequestParam(defaultValue = "false") boolean overdueOnly,
            @SortableBy(
                            value = {"overdue", "total", "prepaid"},
                            defaultSort = "overdue,desc")
                    PageQuery page) {
        PartnerDebtSummary summary = service.debtsByPartner(partnerType, partnerId, overdueOnly, page.toPageable());
        return new PartnerDebtSummaryView(
                summary.asOf(),
                debtView(summary.totals()),
                PageResult.of(summary.partners())
                        .map(row -> new PartnerDebtView(row.partnerId(), debtView(row.amounts()))));
    }

    /** Một khoản mở kèm các lần khớp đã chạm nó. */
    @GetMapping("/api/open-items/{id}")
    public ResponseEntity<OpenItemDetailView> getOpenItem(@PathVariable UUID id) {
        OpenItemService.OpenItemDetail detail = service.getItem(id);
        Map<UUID, Clearing> byId =
                detail.clearings().stream().collect(Collectors.toMap(Clearing::getId, Function.identity()));
        List<OpenItemClearingRefView> refs = detail.lines().stream()
                .map(line -> {
                    Clearing clearing = byId.get(line.getClearingId());
                    if (clearing == null) {
                        throw new IllegalStateException("Thiếu lần khớp " + line.getClearingId());
                    }
                    return new OpenItemClearingRefView(
                            clearing.getId(),
                            clearing.getKind(),
                            clearing.getStatus(),
                            line.getAmount(),
                            clearing.getCreatedAt());
                })
                .toList();
        return ResponseEntity.ok()
                .eTag(ETags.of(detail.item().getVersion()))
                .body(new OpenItemDetailView(itemView(detail.item()), refs));
    }

    /** Lần khớp, lọc theo đối tượng và trạng thái. */
    @GetMapping("/api/open-item-clearings")
    public PageResult<OpenItemClearingView> listOpenItemClearings(
            @RequestParam(required = false) @Nullable UUID partnerId,
            @RequestParam(required = false) @Nullable ClearingStatus status,
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery page) {
        return PageResult.of(service.pageClearings(partnerId, status, page.toPageable()))
                .map(OpenItemController::clearingView);
    }

    @GetMapping("/api/open-item-clearings/{id}")
    public ResponseEntity<OpenItemClearingDetailView> getOpenItemClearing(@PathVariable UUID id) {
        return withETag(service.getClearing(id));
    }

    /** Khớp tay các khoản mở cùng tài khoản và đối tượng; tổng phần bên Nợ bằng bên Có. */
    @PostMapping("/api/open-item-clearings")
    public ResponseEntity<OpenItemClearingDetailView> createOpenItemClearing(
            @Valid @RequestBody OpenItemClearingCreateRequest request) {
        OpenItemService.ClearingDetail detail = service.clear(
                request.items().stream()
                        .map(item -> new OpenItemBook.Part(item.openItemId(), item.amount()))
                        .toList(),
                request.note());
        return ResponseEntity.created(URI.create(
                        "/api/open-item-clearings/" + detail.clearing().getId()))
                .eTag(ETags.of(detail.clearing().getVersion()))
                .body(detailView(detail));
    }

    /** Hủy lần khớp kèm lý do; số đã khớp trả về các khoản mở. */
    @PostMapping("/api/open-item-clearings/{id}/cancel")
    public ResponseEntity<OpenItemClearingDetailView> cancelOpenItemClearing(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody OpenItemClearingCancelRequest request) {
        long expected = ETags.parseIfMatch(ifMatch);
        return withETag(service.cancel(id, expected, request.reason()));
    }

    private ResponseEntity<OpenItemClearingDetailView> withETag(OpenItemService.ClearingDetail detail) {
        return ResponseEntity.ok()
                .eTag(ETags.of(detail.clearing().getVersion()))
                .body(detailView(detail));
    }

    private static DebtAmountsView debtView(PartnerDebtSummary.Amounts amounts) {
        return new DebtAmountsView(
                amounts.total(),
                amounts.notDue(),
                amounts.overdue(),
                amounts.overdue1To30(),
                amounts.overdue31To60(),
                amounts.overdue61To90(),
                amounts.overdueOver90(),
                amounts.noDueDate(),
                amounts.prepaid());
    }

    private static OpenItemView itemView(OpenItem item) {
        return new OpenItemView(
                item.getId(),
                item.getAccountCode(),
                item.getPartnerType(),
                item.getPartnerId(),
                item.getOrgUnitId(),
                item.getSide(),
                item.getAmount(),
                item.getOpenAmount(),
                item.getStatus(),
                item.getDocDate(),
                item.getDueDate(),
                item.getSourceDocType(),
                item.getSourceDocId(),
                item.getSourceDocNo(),
                item.getSettlesDocType(),
                item.getSettlesDocId(),
                item.getJournalEntryId(),
                item.getVersion());
    }

    private static OpenItemClearingView clearingView(Clearing clearing) {
        return new OpenItemClearingView(
                clearing.getId(),
                clearing.getKind(),
                clearing.getAccountCode(),
                clearing.getPartnerType(),
                clearing.getPartnerId(),
                clearing.getAmount(),
                clearing.getJournalEntryId(),
                clearing.getNote(),
                clearing.getStatus(),
                clearing.getCancelReason(),
                clearing.getCancelledAt(),
                clearing.getCancelledBy(),
                clearing.getCreatedAt(),
                clearing.getCreatedBy(),
                clearing.getVersion());
    }

    private OpenItemClearingDetailView detailView(OpenItemService.ClearingDetail detail) {
        Map<UUID, OpenItemSourceView> found = sources.of(
                detail.lines().stream().map(ClearingLine::getOpenItemId).toList());
        return new OpenItemClearingDetailView(
                clearingView(detail.clearing()),
                detail.lines().stream()
                        .map(line -> new OpenItemClearingLineView(
                                line.getOpenItemId(),
                                line.getAmount(),
                                Objects.requireNonNull(found.get(line.getOpenItemId()), "openItem")))
                        .toList());
    }

    /** {@code totals} là tổng của mọi đối tác khớp bộ lọc, không chỉ của trang này. */
    public record PartnerDebtSummaryView(
            LocalDate asOf, DebtAmountsView totals, PageResult<PartnerDebtView> partners) {}

    public record PartnerDebtView(UUID partnerId, DebtAmountsView amounts) {}

    /**
     * {@code total} = chưa tới hạn + quá hạn + không khai hạn. {@code prepaid} là tiền trả trước hoặc trả thừa, để riêng, không trừ vào
     * {@code total}.
     */
    public record DebtAmountsView(
            BigDecimal total,
            BigDecimal notDue,
            BigDecimal overdue,
            BigDecimal overdue1To30,
            BigDecimal overdue31To60,
            BigDecimal overdue61To90,
            BigDecimal overdueOver90,
            BigDecimal noDueDate,
            BigDecimal prepaid) {}

    /** Thân khớp tay: các khoản mở và số khớp của từng khoản. */
    public record OpenItemClearingCreateRequest(
            @NotNull @Size(min = 2, max = OpenItemService.MAX_PARTS)
            List<@NotNull @Valid OpenItemClearingItemRequest> items,

            @Nullable @Size(max = 500) String note) {}

    public record OpenItemClearingItemRequest(
            @NotNull UUID openItemId, @NotNull BigDecimal amount) {}

    /** Thân hủy lần khớp: lý do 10–500 ký tự. */
    public record OpenItemClearingCancelRequest(
            @NotBlank @Size(min = 10, max = 500) String reason) {}

    public record OpenItemView(
            UUID id,
            String accountCode,
            PartnerType partnerType,
            UUID partnerId,
            UUID orgUnitId,
            ItemSide side,
            BigDecimal amount,
            BigDecimal openAmount,
            OpenItemStatus status,
            LocalDate docDate,
            @Nullable LocalDate dueDate,
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String sourceDocNo,
            @Nullable String settlesDocType,
            @Nullable UUID settlesDocId,
            UUID journalEntryId,
            long version) {}

    public record OpenItemClearingRefView(
            UUID clearingId, ClearingKind kind, ClearingStatus status, BigDecimal amount, Instant createdAt) {}

    public record OpenItemDetailView(OpenItemView item, List<OpenItemClearingRefView> clearings) {}

    public record OpenItemClearingView(
            UUID id,
            ClearingKind kind,
            String accountCode,
            PartnerType partnerType,
            UUID partnerId,
            BigDecimal amount,
            @Nullable UUID journalEntryId,
            @Nullable String note,
            ClearingStatus status,
            @Nullable String cancelReason,
            @Nullable Instant cancelledAt,
            @Nullable UUID cancelledBy,
            Instant createdAt,
            UUID createdBy,
            long version) {}

    public record OpenItemClearingLineView(UUID openItemId, BigDecimal amount, OpenItemSourceView openItem) {}

    public record OpenItemClearingDetailView(OpenItemClearingView clearing, List<OpenItemClearingLineView> lines) {}
}
