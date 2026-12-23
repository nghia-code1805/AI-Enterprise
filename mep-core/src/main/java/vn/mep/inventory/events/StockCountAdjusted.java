package vn.mep.inventory.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>INV-ADJ</b> (mục 6, thiết kế GĐ 2 mục 4.6): biên bản kiểm kê đã duyệt và điều chỉnh tồn. Hàng thiếu: Nợ 1381
 * ({@link #shortageTotal}) / Có tài khoản của nhóm hàng ({@link #shortageByGroup}); hàng thừa: Nợ tài khoản của nhóm hàng
 * ({@link #surplusByGroup}) / Có 3381 ({@link #surplusTotal}). Hai khoản chờ xử lý kết chuyển bằng phiếu kế toán theo quyết định xử lý.
 *
 * @param documentType luôn là {@value #DOCUMENT_TYPE}; biên bản đã {@code POSTED} lúc duyệt
 * @param orgUnitId    đơn vị của kho
 * @param warehouseId  kho kiểm kê
 */
public record StockCountAdjusted(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID warehouseId,
        GroupAmounts shortageByGroup,
        BigDecimal shortageTotal,
        GroupAmounts surplusByGroup,
        BigDecimal surplusTotal)
        implements PostableEvent {

    /** Loại chứng từ nguồn. */
    public static final String DOCUMENT_TYPE = "STOCK_COUNT";

    /** Loại sự kiện của outbox. */
    public static final String EVENT_TYPE = "inv.StockCountAdjusted";

    /** Mã sự kiện của mục 6. */
    public static final String EVENT_CODE = "INV-ADJ";
}
