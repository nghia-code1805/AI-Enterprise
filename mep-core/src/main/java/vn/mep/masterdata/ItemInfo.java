package vn.mep.masterdata;

import java.util.UUID;

/**
 * Mặt hàng như module khác cần biết để lập phiếu kho, đơn mua, đơn bán (ADR 0028, GĐ 2): mã, tên, nhóm hạch toán, đơn vị cơ
 * sở, cách theo dõi, có hạn dùng không, có lưu kho không và còn dùng không.
 *
 * @param id              id mặt hàng
 * @param code            mã mặt hàng
 * @param name            tên mặt hàng
 * @param accountingGroup nhóm hạch toán (nhãn; tài khoản do quy tắc hạch toán chọn)
 * @param baseUomId       đơn vị tính cơ sở: tồn, giữ hàng và giá chỉ dùng đơn vị này
 * @param tracking        theo dõi theo lô, serial hay không
 * @param hasExpiry       lô có hạn dùng bắt buộc
 * @param stocked         {@code false} với dịch vụ: không nhập, không xuất kho
 * @param active          đang dùng ({@code ACTIVE})
 * @param vatCategory     loại thuế GTGT (thuế suất tra bằng {@link MasterDataApi#vatRate})
 */
public record ItemInfo(
        UUID id,
        String code,
        String name,
        AccountingGroup accountingGroup,
        UUID baseUomId,
        ItemTracking tracking,
        boolean hasExpiry,
        boolean stocked,
        boolean active,
        VatCategory vatCategory) {}
