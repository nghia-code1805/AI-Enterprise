package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.placement.PutAwayService.PutAwayReason;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Gợi ý lấy hàng ở đâu và cất hàng vào đâu; chỉ đọc. Quyền kiểm ở service. */
@RestController
@Profile("api")
public class PlacementController {

    private final PickSuggestionService picks;
    private final PutAwayService putAway;

    PlacementController(PickSuggestionService picks, PutAwayService putAway) {
        this.picks = picks;
        this.putAway = putAway;
    }

    /**
     * Lô và ô nên lấy. Gửi {@code warehouseId}, {@code itemId}, {@code quantity} (đơn vị cơ sở) cho một mặt hàng, hoặc
     * {@code sourceDocType}, {@code sourceDocId}, {@code moveType} cho phần còn lại của một chứng từ nguồn; khi đó {@code lines} dùng
     * thẳng làm dòng của {@code POST /api/stock-moves/from-source}. {@code date} là ngày xét hạn dùng, trống là hôm nay.
     */
    @GetMapping("/api/pick-suggestions")
    public PickSuggestionView pick(
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID itemId,
            @RequestParam(required = false) @Nullable BigDecimal quantity,
            @RequestParam(required = false) @Nullable String sourceDocType,
            @RequestParam(required = false) @Nullable UUID sourceDocId,
            @RequestParam(required = false) @Nullable MoveType moveType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate date) {
        boolean bySource = sourceDocType != null || sourceDocId != null || moveType != null;
        boolean byItem = warehouseId != null || itemId != null || quantity != null;
        List<FieldViolation> violations = new ArrayList<>();
        if (bySource && byItem) {
            violations.add(
                    new FieldViolation("sourceDocId", "Hỏi theo chứng từ nguồn hoặc theo mặt hàng, không cả hai."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        if (bySource) {
            if (sourceDocType == null || sourceDocId == null) {
                throw invalid(List.of(new FieldViolation(
                        sourceDocType == null ? "sourceDocType" : "sourceDocId",
                        "Nêu loại và id của chứng từ nguồn.")));
            }
            return view(picks.forSource(sourceDocType, sourceDocId, moveType, date));
        }
        if (warehouseId == null || itemId == null || quantity == null || quantity.signum() <= 0) {
            throw invalid(List.of(new FieldViolation(
                    warehouseId == null ? "warehouseId" : itemId == null ? "itemId" : "quantity",
                    "Nêu kho, mặt hàng và số lượng lớn hơn 0.")));
        }
        return view(picks.forItem(warehouseId, itemId, quantity, date));
    }

    /** Tối đa 10 ô nên cất, kèm lý do; {@code lotNo} trống thì không xét ô cùng lô. */
    @GetMapping("/api/put-away-suggestions")
    public List<PutAwaySuggestionView> putAway(
            @RequestParam UUID warehouseId,
            @RequestParam UUID itemId,
            @RequestParam(required = false) @Nullable String lotNo) {
        return putAway.suggest(warehouseId, itemId, lotNo).stream()
                .map(suggestion -> new PutAwaySuggestionView(
                        suggestion.locationId(), suggestion.locationCode(), suggestion.reason()))
                .toList();
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(CommonErrorCode.VALIDATION, "Tham số gợi ý không hợp lệ.", violations);
    }

    private static PickSuggestionView view(PickSuggestionService.Suggestion suggestion) {
        return new PickSuggestionView(
                suggestion.warehouseId(),
                suggestion.demands().stream()
                        .map(demand -> new PickDemandView(
                                demand.sourceLineId(),
                                demand.itemId(),
                                demand.uomId(),
                                demand.required(),
                                demand.shortage(),
                                demand.expiredQuantity()))
                        .toList(),
                suggestion.lines().stream()
                        .map(line -> new PickLineView(
                                line.sourceLineId(),
                                line.itemId(),
                                line.lotId(),
                                line.lotNo(),
                                line.expiryDate(),
                                line.locationId(),
                                line.locationCode(),
                                line.uomId(),
                                line.quantity()))
                        .toList());
    }

    public record PickSuggestionView(UUID warehouseId, List<PickDemandView> demands, List<PickLineView> lines) {}

    /** Số theo đơn vị cơ sở; {@code expiredQuantity} là hàng còn lại ở lô đã hết hạn, không được gợi ý. */
    public record PickDemandView(
            @Nullable UUID sourceLineId,
            UUID itemId,
            UUID uomId,
            BigDecimal required,
            BigDecimal shortage,
            BigDecimal expiredQuantity) {}

    /** {@code uomId} luôn là đơn vị cơ sở; {@code locationId} trống là hàng chưa xếp ô. */
    public record PickLineView(
            @Nullable UUID sourceLineId,
            UUID itemId,
            @Nullable UUID lotId,
            @Nullable String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable UUID locationId,
            @Nullable String locationCode,
            UUID uomId,
            BigDecimal quantity) {}

    public record PutAwaySuggestionView(UUID locationId, String locationCode, PutAwayReason reason) {}
}
