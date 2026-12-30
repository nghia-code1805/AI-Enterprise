package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockPartnerType;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.platform.kernel.DocumentStatus;

/** Phần còn lại của một chứng từ nguồn để điền sẵn phiếu kho ({@code GET /api/stock-moves/source-draft}). Quyền kiểm ở service. */
@RestController
@Profile("api")
public class MoveDraftController {

    private final MoveDraftService service;

    MoveDraftController(MoveDraftService service) {
        this.service = service;
    }

    /** {@code moveType} trống được khi chứng từ chỉ có một loại phiếu, hoặc có loại mặc định (đơn mua là nhập mua). */
    @GetMapping("/api/stock-moves/source-draft")
    public StockMoveSourceDraftView get(
            @RequestParam String sourceDocType,
            @RequestParam UUID sourceDocId,
            @RequestParam(required = false) @Nullable MoveType moveType) {
        MoveDraftService.MoveDraft found = service.of(sourceDocType, sourceDocId, moveType);
        StockMoveService.SourceRemainder remainder = found.remainder();
        SourceDraft draft = remainder.draft();
        SourceDraft.Origin origin = draft.origin();
        MoveType type = remainder.source().moveType();
        return new StockMoveSourceDraftView(
                sourceDocType,
                sourceDocId,
                origin == null ? null : origin.docNo(),
                type,
                type.direction(),
                draft.warehouseId(),
                draft.partnerType(),
                draft.partnerId(),
                found.lines().stream()
                        .map(line -> new StockMoveSourceLineView(
                                line.sourceLineId(),
                                line.item().id(),
                                line.item().tracking(),
                                line.item().hasExpiry(),
                                line.uomId(),
                                line.quantity(),
                                line.item().baseUomId(),
                                line.baseQuantity(),
                                line.lotNo(),
                                line.locationId()))
                        .toList(),
                remainder.unfinished().stream()
                        .map(move ->
                                new StockMoveUnfinishedView(move.requireId(), move.getStatus(), move.getCreatedBy()))
                        .toList());
    }

    /** {@code unfinished}: các phiếu cùng loại đang làm dở cho chính chứng từ này. */
    public record StockMoveSourceDraftView(
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String sourceDocNo,
            MoveType moveType,
            MoveDirection direction,
            UUID warehouseId,
            @Nullable StockPartnerType partnerType,
            @Nullable UUID partnerId,
            List<StockMoveSourceLineView> lines,
            List<StockMoveUnfinishedView> unfinished) {}

    /**
     * Một dòng còn phần chưa làm: {@code quantity} theo đơn vị của dòng nguồn, {@code baseQuantity} theo đơn vị cơ sở. {@code lotNo} là lô
     * bắt buộc; {@code locationId} là ô quen của mặt hàng, chỉ có khi nhập.
     */
    public record StockMoveSourceLineView(
            UUID sourceLineId,
            UUID itemId,
            ItemTracking tracking,
            boolean hasExpiry,
            UUID uomId,
            BigDecimal quantity,
            UUID baseUomId,
            BigDecimal baseQuantity,
            @Nullable String lotNo,
            @Nullable UUID locationId) {}

    public record StockMoveUnfinishedView(
            UUID id, DocumentStatus status, @Nullable UUID createdBy) {}
}
