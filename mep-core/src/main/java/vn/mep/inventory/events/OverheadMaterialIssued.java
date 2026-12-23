package vn.mep.inventory.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Phiếu xuất vật tư, công cụ dụng cụ dùng chung đã ghi sổ (mục 6, thiết kế GĐ 2 mục 4.7). Một record cho hai mã sự kiện:
 * <ul>
 *   <li><b>INV-OH</b> ({@link #EVENT_TYPE}): Nợ tài khoản chi phí của từng dòng ở đơn vị chịu chi phí / Có tài khoản của nhóm hàng ở đơn
 *       vị của kho. Dòng qua 242 thì bộ hạch toán tạo thêm thẻ chi phí chờ phân bổ cùng transaction (D-17);</li>
 *   <li><b>INV-OH-REV</b> ({@link #EVENT_TYPE_REVERSAL}): phiếu đảo, đổi bên. Phiếu có dòng qua 242 không đảo được.</li>
 * </ul>
 *
 * @param documentId id phiếu xuất (hoặc phiếu đảo)
 * @param orgUnitId  đơn vị của kho xuất
 * @param byGroup    giá trị xuất theo nhóm hạch toán
 * @param total      tổng giá trị
 * @param lines      các dòng chi phí
 */
public record OverheadMaterialIssued(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        GroupAmounts byGroup,
        BigDecimal total,
        List<Line> lines)
        implements PostableEvent {

    public OverheadMaterialIssued {
        lines = List.copyOf(lines);
    }

    /** INV-OH: xuất dùng chung. */
    public static final String EVENT_TYPE = "inv.OverheadMaterialIssued";

    public static final String EVENT_CODE = "INV-OH";

    /** INV-OH-REV: đảo phiếu xuất dùng chung. */
    public static final String EVENT_TYPE_REVERSAL = "inv.OverheadMaterialIssueReversed";

    public static final String EVENT_CODE_REVERSAL = "INV-OH-REV";

    /**
     * Một dòng chi phí.
     *
     * @param lineNo                       số dòng của phiếu, đứng sau số phiếu trong mã thẻ 242
     * @param itemName                     tên mặt hàng, thành tên thẻ 242
     * @param expenseAccountCode           tài khoản Nợ
     * @param expenseOrgUnitId             đơn vị chịu chi phí
     * @param amount                       giá trị xuất (VND)
     * @param allocationMonths             số tháng phân bổ, chỉ khi qua 242
     * @param allocationStart              tháng phân bổ đầu tiên
     * @param allocationExpenseAccountCode tài khoản chi phí được phân bổ vào
     */
    public record Line(
            int lineNo,
            String itemName,
            String expenseAccountCode,
            UUID expenseOrgUnitId,
            BigDecimal amount,
            @Nullable Integer allocationMonths,
            @Nullable LocalDate allocationStart,
            @Nullable String allocationExpenseAccountCode) {}
}
