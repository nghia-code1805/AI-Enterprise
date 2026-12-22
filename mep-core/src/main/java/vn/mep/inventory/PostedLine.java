package vn.mep.inventory;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.AccountingGroup;

/**
 * Dòng phiếu kho đã ghi sổ, kèm giá trị do kho tính, cho chứng từ nguồn phát sự kiện hạch toán (PUR-GR, SAL-DLV…).
 *
 * @param lineId          id dòng phiếu kho
 * @param sourceLineId    dòng của chứng từ nguồn; trống với phiếu không có nguồn
 * @param itemId          mặt hàng
 * @param accountingGroup nhóm hạch toán của mặt hàng lúc ghi sổ
 * @param baseQuantity    số lượng theo đơn vị cơ sở
 * @param amount          giá trị dòng (VND): giá nhập của dòng nhập, giá xuất của dòng xuất
 * @param warehouseId     kho của dòng
 * @param consignment     kho là kho hàng gửi bán ({@code CONSIGNMENT}, tài khoản 157)
 */
public record PostedLine(
        UUID lineId,
        @Nullable UUID sourceLineId,
        UUID itemId,
        AccountingGroup accountingGroup,
        BigDecimal baseQuantity,
        BigDecimal amount,
        UUID warehouseId,
        boolean consignment) {}
