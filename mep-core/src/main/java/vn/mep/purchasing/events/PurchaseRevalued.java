package vn.mep.purchasing.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>PUR-REVAL</b> (ADR 0068): lúc đảo một chứng từ mua, số còn tồn đã khác lúc ghi nên phần chênh lệch giá chia lại giữa hàng tồn và
 * hàng đã xuất. Đi kèm phiếu đảo nhưng là bút toán riêng; không quyết định trạng thái của phiếu đảo.
 * <ul>
 *   <li>Nợ tài khoản của nhóm {@link #priceIncreaseByGroup}, Nợ 632 {@link #cogsIncrease};</li>
 *   <li>Có tài khoản của nhóm {@link #priceDecreaseByGroup}, Có 632 {@link #cogsDecrease}.</li>
 * </ul>
 *
 * @param documentType luôn là {@value #DOCUMENT_TYPE}
 * @param documentId   id phiếu đảo
 * @param docNo        số phiếu đảo
 */
public record PurchaseRevalued(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        GroupAmounts priceIncreaseByGroup,
        GroupAmounts priceDecreaseByGroup,
        BigDecimal cogsIncrease,
        BigDecimal cogsDecrease)
        implements PostableEvent {

    public PurchaseRevalued {
        BigDecimal debit = priceIncreaseByGroup.total().add(cogsIncrease);
        BigDecimal credit = priceDecreaseByGroup.total().add(cogsDecrease);
        if (debit.compareTo(credit) != 0) {
            throw new IllegalArgumentException("PUR-REVAL không cân: Nợ " + debit + " khác Có " + credit + ".");
        }
    }

    /** Khác loại của phiếu đảo: bút toán này không phải bút toán chính của phiếu. */
    public static final String DOCUMENT_TYPE = "PURCHASE_REVALUATION";

    public static final String EVENT_TYPE = "pur.PurchaseRevalued";

    public static final String EVENT_CODE = "PUR-REVAL";
}
