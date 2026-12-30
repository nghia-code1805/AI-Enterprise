package vn.mep.inventory.internal.movement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.StockPartnerType;
import vn.mep.inventory.internal.CostVisibility;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.LotIssue;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Phiếu kho ({@code /api/stock-moves}, ADR 0046): nhập, xuất, chuyển chung một tài nguyên, phân biệt bằng {@code direction}.
 * Quyền và phạm vi kho kiểm ở {@link StockMoveService}; sửa, duyệt, trả về, xóa cần {@code If-Match}. Đơn giá và giá trị là
 * giá vốn: trả {@code null} khi người xem thiếu {@code inventory.cost:read}.
 */
@RestController
@Profile("api")
@RequestMapping(StockMoveController.BASE_PATH)
public class StockMoveController {

    static final String BASE_PATH = "/api/stock-moves";

    private final StockMoveService service;
    private final StockMovePrint print;

    StockMoveController(StockMoveService service, StockMovePrint print) {
        this.service = service;
        this.print = print;
    }

    /** Phiếu có ngày trong {@code [from, to]}, lọc theo hướng, trạng thái, kho (đi hoặc đến); không kèm dòng. */
    @GetMapping
    public PageResult<StockMoveSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable MoveDirection direction,
            @RequestParam(required = false) @Nullable MoveType moveType,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID partnerId,
            @RequestParam(required = false) @Nullable UUID sourceDocId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new StockMoveService.Filter(
                                q, direction, moveType, status, warehouseId, partnerId, sourceDocId),
                        pageQuery.toPageable()))
                .map(StockMoveController::summary);
    }

    /** Lập phiếu tay (tồn đầu kỳ, chuyển kho): 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<StockMoveDetailView> create(@Valid @RequestBody StockMoveCreateRequest request) {
        StockMove move = service.create(new StockMoveService.ManualInput(
                request.moveType(),
                request.docDate(),
                request.warehouseId(),
                request.toWarehouseId(),
                request.note(),
                lines(request.lines())));
        return created(move);
    }

    /** Lập phiếu từ chứng từ nguồn (nhập mua, xuất bán…): 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping("/from-source")
    public ResponseEntity<StockMoveDetailView> createFromSource(
            @Valid @RequestBody StockMoveFromSourceRequest request) {
        List<StockMoveLineRequest> requested = request.lines();
        StockMove move = service.createFromSource(new StockMoveService.SourceInput(
                request.sourceDocType(),
                request.sourceDocId(),
                request.moveType(),
                request.docDate(),
                request.note(),
                requested == null ? null : lines(requested)));
        return created(move);
    }

    @GetMapping("/{id}")
    public ResponseEntity<StockMoveDetailView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa phiếu nháp: thay ngày, ghi chú, kho (phiếu lập tay) và cả bộ dòng. */
    @PutMapping("/{id}")
    public ResponseEntity<StockMoveDetailView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StockMoveUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                new StockMoveService.UpdateInput(
                        request.docDate(),
                        request.warehouseId(),
                        request.toWarehouseId(),
                        request.note(),
                        lines(request.lines()))));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<StockMoveDetailView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable StockMoveCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Xác nhận (duyệt) một cấp; duyệt đủ cấp thì phiếu được cấp số, ghi sổ tồn và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<StockMoveDetailView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable StockMoveApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    /** Trả phiếu về nháp; ý kiến bắt buộc. */
    @PostMapping("/{id}/return")
    public ResponseEntity<StockMoveDetailView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable StockMoveCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của phiếu đã ghi sổ: 201 kèm phiếu đảo. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<StockMoveDetailView> reverse(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable StockMoveReverseRequest request) {
        StockMove reversal = service.reverse(
                id, request == null ? null : request.docDate(), request == null ? null : request.note());
        return created(reversal);
    }

    /**
     * Bản in PDF, dựng lúc hỏi (ADR 0075). {@code DELIVERY_NOTE} chỉ cho phiếu xuất bán và không bao giờ có giá; phiếu kho có đơn giá, thành
     * tiền khi người in được xem giá vốn.
     */
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(
            @PathVariable UUID id, @RequestParam(defaultValue = "VOUCHER") StockMovePrint.StockMoveForm form) {
        return print.pdf(id, form).toResponse();
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    /** Dòng của phiếu xuất lấy lô khác lô phải lấy trước, hoặc lô đã hết hạn: chỉ cảnh báo cho người duyệt. */
    @GetMapping("/{id}/lot-checks")
    public List<StockMoveLotCheckView> lotChecks(@PathVariable UUID id) {
        return service.lotChecks(id).stream()
                .map(check -> new StockMoveLotCheckView(
                        check.lineId(), check.lineNo(), check.issue(), check.skippedLotId(), check.skippedLotNo()))
                .toList();
    }

    private ResponseEntity<StockMoveDetailView> created(StockMove move) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + move.requireId()))
                .eTag(ETags.of(move))
                .body(view(move));
    }

    private ResponseEntity<StockMoveDetailView> withETag(StockMove move) {
        return ResponseEntity.ok().eTag(ETags.of(move)).body(view(move));
    }

    private static List<StockMoveService.LineInput> lines(List<StockMoveLineRequest> lines) {
        requireCompleteUse(lines);
        return lines.stream()
                .map(line -> new StockMoveService.LineInput(
                        line.sourceLineId(),
                        line.itemId(),
                        line.uomId(),
                        line.quantity(),
                        line.unitCost(),
                        line.locationId(),
                        line.toLocationId(),
                        line.lotNo(),
                        line.expiryDate(),
                        line.manufacturedOn(),
                        line.rejectedQuantity(),
                        line.inspectionNote(),
                        overhead(line),
                        line.amount()))
                .toList();
    }

    /** Nêu dở nơi chịu chi phí thì từ chối: bỏ qua sẽ khiến phiếu lập từ chứng từ nguồn dùng tài khoản gợi ý thay cho cái người lập chọn. */
    private static void requireCompleteUse(List<StockMoveLineRequest> lines) {
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            StockMoveLineRequest line = lines.get(i);
            String account = line.expenseAccountCode();
            boolean complete = account != null && !account.isBlank() && line.expenseOrgUnitId() != null;
            boolean any = account != null
                    || line.expenseOrgUnitId() != null
                    || line.allocationMonths() != null
                    || line.allocationStart() != null
                    || line.allocationExpenseAccountCode() != null;
            if (any && !complete) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].expenseAccountCode", "Nhập cả tài khoản và đơn vị chịu chi phí."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(InventoryErrorCode.STOCK_MOVE_INVALID, "Phiếu kho không hợp lệ.", violations);
        }
    }

    private static @Nullable OverheadUse overhead(StockMoveLineRequest line) {
        String account = line.expenseAccountCode();
        UUID orgUnit = line.expenseOrgUnitId();
        if (account == null || account.isBlank() || orgUnit == null) {
            // Thiếu một trong hai: service báo dòng xuất dùng chung chưa có nơi chịu chi phí.
            return null;
        }
        String target = line.allocationExpenseAccountCode();
        return new OverheadUse(
                account.strip(),
                orgUnit,
                line.allocationMonths(),
                line.allocationStart(),
                target == null || target.isBlank() ? null : target.strip());
    }

    private StockMoveDetailView view(StockMove move) {
        boolean cost = CostVisibility.canSeeCost();
        Map<UUID, Lot> lots = service.lotsOf(move);
        return new StockMoveDetailView(
                move.requireId(),
                move.direction(),
                move.documentType(),
                move.getMoveType(),
                move.getDocNo(),
                move.getDocDate(),
                move.getStatus(),
                move.getOrgUnitId(),
                move.getWarehouseId(),
                move.getToWarehouseId(),
                move.getSourceDocType(),
                move.getSourceDocId(),
                move.getPartnerType(),
                move.getPartnerId(),
                move.getNote(),
                move.getReversalOfId(),
                service.reversalOf(move).orElse(null),
                move.isSourceException(),
                move.sortedLines().stream()
                        .map(line -> line(line, line.getLotId() == null ? null : lots.get(line.getLotId()), cost))
                        .toList());
    }

    private static StockMoveLineView line(StockMoveLine line, @Nullable Lot lot, boolean cost) {
        return new StockMoveLineView(
                line.requireId(),
                line.getLineNo(),
                line.getItemId(),
                line.getUomId(),
                line.getQuantity(),
                line.getBaseQuantity(),
                line.getLocationId(),
                line.getToLocationId(),
                line.getLotId(),
                lot == null ? null : lot.getLotNo(),
                lot == null ? null : lot.getExpiryDate(),
                lot == null ? null : lot.getManufacturedOn(),
                cost ? line.getUnitCost() : null,
                cost ? line.getAmount() : null,
                line.getSourceLineId(),
                line.getOriginalLineId(),
                line.getRejectedQuantity(),
                line.getInspectionNote(),
                line.getOverhead(),
                line.getLotIssue(),
                line.getSkippedLotId());
    }

    private static StockMoveSummaryView summary(StockMove move) {
        return new StockMoveSummaryView(
                move.requireId(),
                move.direction(),
                move.getMoveType(),
                move.getDocNo(),
                move.getDocDate(),
                move.getStatus(),
                move.getOrgUnitId(),
                move.getWarehouseId(),
                move.getToWarehouseId(),
                move.getSourceDocType(),
                move.getSourceDocId(),
                move.getPartnerType(),
                move.getPartnerId(),
                move.documentSummary(),
                move.getReversalOfId(),
                move.getCreatedBy());
    }

    /**
     * Một dòng gửi lên. Phiếu lập tay: {@code itemId}, {@code uomId} bắt buộc; phiếu từ nguồn: {@code sourceLineId} bắt buộc,
     * mặt hàng, đơn vị, đơn giá theo nguồn; riêng dòng xuất được nêu {@code uomId} là đơn vị cơ sở của mặt hàng. {@code unitCost} chỉ cho nhập tồn đầu kỳ và phế liệu thu hồi. {@code rejectedQuantity} (số không đạt
     * kiểm tra đầu vào, không vào kho) và {@code inspectionNote} chỉ cho dòng nhập mua và nhập sản phẩm. Năm trường cuối chỉ cho
     * phiếu xuất dùng chung: tài khoản và đơn vị chịu chi phí, và lịch phân bổ khi tài khoản là 242.
     */
    public record StockMoveLineRequest(
            @Nullable UUID sourceLineId,
            @Nullable UUID itemId,
            @Nullable UUID uomId,
            @NotNull @Positive BigDecimal quantity,
            @Nullable BigDecimal unitCost,
            @Nullable UUID locationId,
            @Nullable UUID toLocationId,
            @Nullable @Size(max = 100) String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable LocalDate manufacturedOn,
            @Nullable @PositiveOrZero BigDecimal rejectedQuantity,
            @Nullable @Size(max = 500) String inspectionNote,
            @Nullable @Size(max = 20) String expenseAccountCode,
            @Nullable UUID expenseOrgUnitId,
            @Nullable Integer allocationMonths,
            @Nullable LocalDate allocationStart,
            @Nullable @Size(max = 20) String allocationExpenseAccountCode,
            @Nullable @PositiveOrZero BigDecimal amount) {}

    /** Phiếu lập tay: {@code moveType} là {@code OPENING} (tồn đầu kỳ), {@code TRANSFER} (chuyển kho) hoặc {@code OVERHEAD} (xuất dùng chung). */
    public record StockMoveCreateRequest(
            @NotNull MoveType moveType,
            @NotNull LocalDate docDate,
            @NotNull UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable @Size(max = 500) String note,
            @NotNull @Size(min = 1, max = 500) List<@Valid @NotNull StockMoveLineRequest> lines) {}

    /**
     * Phiếu từ chứng từ nguồn; {@code lines} trống là mọi dòng nguồn còn lại. {@code moveType} bắt buộc khi nguồn có nhiều loại phiếu
     * (lệnh sản xuất).
     */
    public record StockMoveFromSourceRequest(
            @NotBlank @Size(max = 30) String sourceDocType,
            @NotNull UUID sourceDocId,
            @Nullable MoveType moveType,
            @NotNull LocalDate docDate,
            @Nullable @Size(max = 500) String note,
            @Nullable @Size(max = 500) List<@Valid @NotNull StockMoveLineRequest> lines) {}

    /** Sửa phiếu nháp; {@code warehouseId}, {@code toWarehouseId} trống là giữ nguyên. */
    public record StockMoveUpdateRequest(
            @NotNull LocalDate docDate,
            @Nullable UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable @Size(max = 500) String note,
            @NotNull @Size(min = 1, max = 500) List<@Valid @NotNull StockMoveLineRequest> lines) {}

    public record StockMoveCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record StockMoveApproveRequest(
            @Nullable @Size(max = 500) String comment,
            @Nullable @Size(max = 500) String exceptionReason) {}

    public record StockMoveReverseRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 500) String note) {}

    public record StockMoveLineView(
            UUID id,
            int lineNo,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            @Nullable UUID locationId,
            @Nullable UUID toLocationId,
            @Nullable UUID lotId,
            @Nullable String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable LocalDate manufacturedOn,
            @Nullable BigDecimal unitCost,
            @Nullable BigDecimal amount,
            @Nullable UUID sourceLineId,
            @Nullable UUID originalLineId,
            @Nullable BigDecimal rejectedQuantity,
            @Nullable String inspectionNote,
            @Nullable OverheadUse overhead,
            @Nullable LotIssue lotIssue,
            @Nullable UUID skippedLotId) {}

    public record StockMoveLotCheckView(
            UUID lineId,
            int lineNo,
            LotIssue lotIssue,
            @Nullable UUID skippedLotId,
            @Nullable String skippedLotNo) {}

    /** {@code reversedById} là phiếu đảo của phiếu này, kể cả phiếu đảo còn nháp. */
    public record StockMoveDetailView(
            UUID id,
            MoveDirection direction,
            String documentType,
            MoveType moveType,
            @Nullable String docNo,
            LocalDate docDate,
            DocumentStatus status,
            UUID orgUnitId,
            UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable String sourceDocType,
            @Nullable UUID sourceDocId,
            @Nullable StockPartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable String note,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            boolean sourceException,
            List<StockMoveLineView> lines) {}

    public record StockMoveSummaryView(
            UUID id,
            MoveDirection direction,
            MoveType moveType,
            @Nullable String docNo,
            LocalDate docDate,
            DocumentStatus status,
            UUID orgUnitId,
            UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable String sourceDocType,
            @Nullable UUID sourceDocId,
            @Nullable StockPartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable String summary,
            @Nullable UUID reversalOfId,
            @Nullable UUID createdBy) {}
}
