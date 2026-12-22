package vn.mep.inventory.internal.stock;

import java.time.LocalDate;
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
