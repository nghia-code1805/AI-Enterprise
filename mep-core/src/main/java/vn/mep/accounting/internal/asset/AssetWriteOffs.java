package vn.mep.accounting.internal.asset;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentStatus;

/** Phần thẻ tài sản cố định của chứng từ ghi giảm ({@code internal.disposal}, ADR 0070); gọi trong transaction của chứng từ. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class AssetWriteOffs {

    private final FixedAssetRepository cards;
    private final DepreciationRunRepository runs;
    private final PlatformApi platform;

    AssetWriteOffs(FixedAssetRepository cards, DepreciationRunRepository runs, PlatformApi platform) {
        this.cards = cards;
        this.runs = runs;
        this.platform = platform;
    }

    public List<FixedAsset> cards(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : cards.findAllById(ids);
    }

    /** Như {@link #cards} và khóa dòng, theo id. */
    public List<FixedAsset> cardsForUpdate(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : cards.findAllForUpdate(ids);
    }

    /** Khấu hao còn thiếu tới hết {@code month}, đúng công thức của bảng khấu hao: 0 khi bảng tháng đó đã chạy. */
    public BigDecimal missingDepreciation(FixedAsset card, YearMonth month) {
        return card.depreciationFor(month);
    }

    /** Thẻ có khấu hao đang hiệu lực của tháng sau {@code month}. */
    public Set<UUID> depreciatedAfter(Collection<UUID> ids, YearMonth month) {
        return ids.isEmpty()
                ? Set.of()
                : new HashSet<>(runs.findDepreciatedAfter(ids, monthIndex(month), DocumentStatus.POSTED));
    }

    /**
     * Tháng đã chạy khấu hao mà thẻ sẽ bị thiếu nếu dùng lại với hao mòn {@code accumulated}: đảo ghi giảm lúc này thì khấu hao của tháng đó
     * dồn sang tháng khác.
     */
    public Optional<YearMonth> runWithoutCard(FixedAsset card, BigDecimal accumulated) {
        return runs.latestEffectiveMonth(DocumentStatus.POSTED)
                .map(AssetWriteOffs::month)
                .filter(month -> card.depreciationFor(month, accumulated).signum() > 0);
    }

    public void dispose(FixedAsset card, LocalDate on, UUID disposalId, BigDecimal missingDepreciation) {
        card.dispose(on, disposalId, missingDepreciation);
        saved(card);
    }

    public void restore(FixedAsset card, UUID disposalId, BigDecimal missingDepreciation) {
        card.restore(disposalId, missingDepreciation);
        saved(card);
    }

    private void saved(FixedAsset card) {
        cards.saveAndFlush(card);
        platform.notifyChange(FixedAssetService.TOPIC, card.requireId());
    }

    private static int monthIndex(YearMonth month) {
        return month.getYear() * 12 + month.getMonthValue();
    }

    private static YearMonth month(int index) {
        return YearMonth.of((index - 1) / 12, (index - 1) % 12 + 1);
    }
}
