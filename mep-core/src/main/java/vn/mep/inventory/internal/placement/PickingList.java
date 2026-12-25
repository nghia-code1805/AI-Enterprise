package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.MoveDirection;

/**
 * Danh sách đi lấy hàng cho nhiều phiếu chờ duyệt của một kho (KN-3), xếp theo đường đi; tính lúc xem, không lưu.
 *
 * @param moves các phiếu theo thứ tự người dùng gửi; phiếu chờ duyệt chưa có số nên đánh thứ tự từ 1
 * @param lines các chỗ phải tới; phiếu nào lấy bao nhiêu ở {@code parts}
 */
public record PickingList(UUID warehouseId, String warehouseCode, List<PickingMove> moves, List<PickingLine> lines) {

    /**
     * @param partnerName     khách hàng hoặc nhà cung cấp của phiếu
     * @param toWarehouseCode kho đến, chỉ phiếu chuyển
     */
    public record PickingMove(
            int sequence,
            UUID stockMoveId,
            MoveDirection direction,
            LocalDate docDate,
            @Nullable String partnerName,
            @Nullable String toWarehouseCode,
            @Nullable String note) {}

    /**
     * @param locationId trống là hàng chưa xếp ô, đi lấy sau cùng
     * @param uomId      đơn vị cơ sở của mặt hàng; mọi số lượng theo đơn vị này
     */
    public record PickingLine(
            @Nullable UUID locationId,
            @Nullable String locationCode,
            UUID itemId,
            String itemCode,
            String itemName,
            @Nullable UUID lotId,
            @Nullable String lotNo,
            @Nullable LocalDate expiryDate,
            UUID uomId,
            String uomName,
            BigDecimal quantity,
            List<PickingPart> parts) {}

    /** Phần của một phiếu trong một dòng. */
    public record PickingPart(int sequence, UUID stockMoveId, BigDecimal quantity) {}
}
