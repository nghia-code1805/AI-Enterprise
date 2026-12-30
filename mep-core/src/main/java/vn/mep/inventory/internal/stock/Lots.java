package vn.mep.inventory.internal.stock;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemTracking;

/**
 * Tra và tạo lô cho phiếu kho, trong transaction của người gọi. Không kiểm quyền: service phiếu kho đã kiểm. Hai phiếu nhập
 * đồng thời tạo cùng số lô thì người sau gặp chỉ mục duy nhất ({@code 409 MEP-API-CONFLICT}) và gửi lại.
 */
@Component
public class Lots {

    private final LotRepository lots;

    Lots(LotRepository lots) {
        this.lots = lots;
    }

    /** Lô theo id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Lot> byId(UUID lotId) {
        return lots.findById(lotId);
    }

    /** Lô theo số (không phân biệt hoa thường). */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Lot> find(UUID itemId, String lotNo) {
        return lots.findByItemAndNo(itemId, lotNo.strip());
    }

    /** Các lô theo id, để hiện số lô và hạn dùng. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Lot> byIds(Collection<UUID> lotIds) {
        Map<UUID, Lot> found = new HashMap<>();
        lots.findAllById(lotIds).forEach(lot -> found.put(lot.requireId(), lot));
        return found;
    }

    /**
     * Sửa hạn dùng, ngày sản xuất của lô mà chỉ phiếu {@code moveId} đang dùng. Lô được tạo ngay khi lưu phiếu nhập nháp, nên gõ nhầm ngày
     * thì phải sửa lại được trước khi hàng vào kho.
     *
     * @param moveId phiếu nháp đang lưu; trống khi phiếu chưa có
     * @return {@code false} khi lô đã có ở nơi khác: ngày giữ nguyên
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean correctDates(
            Lot lot, @Nullable UUID moveId, @Nullable LocalDate expiryDate, @Nullable LocalDate manufacturedOn) {
        if (lots.countUses(lot.requireId(), moveId == null ? new UUID(0, 0) : moveId) > 0) {
            return false;
        }
        lot.changeDates(expiryDate, manufacturedOn);
        return true;
    }

    /** Lô theo số, tạo mới khi chưa có. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Lot findOrCreate(
            UUID itemId,
            ItemTracking kind,
            String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable LocalDate manufacturedOn) {
        Objects.requireNonNull(lotNo, "lotNo");
        return find(itemId, lotNo)
                .orElseGet(() -> lots.saveAndFlush(new Lot(itemId, kind, lotNo.strip(), expiryDate, manufacturedOn)));
    }
}
