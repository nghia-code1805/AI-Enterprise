package vn.mep.accounting.internal.asset;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;

/**
 * Đường thứ ba tạo thẻ TSCĐ, ngoài chứng từ ghi tăng: thẻ của chứng từ số dư đầu kỳ (ADR 0045), tạo khi chứng từ đó được duyệt đủ
 * cấp. Thẻ mang nguyên giá và hao mòn lũy kế của hệ thống cũ (hao mòn này là mốc của lịch, {@link FixedAsset#opening}), số tháng
 * khấu hao còn lại và khấu hao từ tháng chuyển đổi. Không kiểm quyền: người gọi (duyệt số dư đầu kỳ) đã kiểm.
 */
@Component
public class OpeningAssetCards {

    private final FixedAssetRepository cards;
    private final PlatformApi platform;

    OpeningAssetCards(FixedAssetRepository cards, PlatformApi platform) {
        this.cards = cards;
        this.platform = platform;
    }

    /**
     * Một thẻ đầu kỳ.
     *
     * @param remainingMonths số tháng khấu hao còn lại kể từ tháng chuyển đổi, ít nhất 1 (thẻ đã khấu hao hết vẫn ghi 1: phần còn
     *                        lại bằng 0 nên không sinh khấu hao)
     */
    public record OpeningAsset(
            String code,
            String name,
            UUID orgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            BigDecimal originalCost,
            BigDecimal accumulatedDepreciation,
            int remainingMonths,
            LocalDate inServiceDate) {

        public OpeningAsset {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(assetAccount, "assetAccount");
            Objects.requireNonNull(accumulatedAccount, "accumulatedAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(originalCost, "originalCost");
            Objects.requireNonNull(accumulatedDepreciation, "accumulatedDepreciation");
            Objects.requireNonNull(inServiceDate, "inServiceDate");
        }
    }

    /** Đã có thẻ mã {@code code} (không phân biệt hoa thường). */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean codeTaken(String code) {
        return cards.existsByCodeIgnoreCase(code);
    }

    /** Tạo các thẻ đầu kỳ, khấu hao từ tháng của {@code conversionDate}; trả id theo thứ tự. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> create(LocalDate conversionDate, List<OpeningAsset> assets) {
        List<UUID> ids = new ArrayList<>(assets.size());
        for (OpeningAsset asset : assets) {
            FixedAsset card = cards.save(FixedAsset.opening(
                    new FixedAsset.Content(
                            asset.code(),
                            asset.name(),
                            asset.orgUnitId(),
                            asset.assetAccount(),
                            asset.accumulatedAccount(),
                            asset.expenseAccount(),
                            asset.originalCost(),
                            asset.accumulatedDepreciation(),
                            asset.remainingMonths(),
                            asset.inServiceDate(),
                            null,
                            null),
                    conversionDate));
            ids.add(card.requireId());
            platform.notifyChange(FixedAssetService.TOPIC, card.requireId());
        }
        cards.flush();
        return ids;
    }
}
