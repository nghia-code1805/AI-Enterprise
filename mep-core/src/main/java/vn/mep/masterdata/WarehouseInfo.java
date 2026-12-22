package vn.mep.masterdata;

import java.util.UUID;

/**
 * Kho như module khác cần biết (ADR 0028, GĐ 2): mã, loại, đơn vị quản lý và còn dùng không.
 *
 * @param id        id kho
 * @param code      mã kho
 * @param type      loại kho ({@code CONSIGNMENT} là kho hàng gửi bán, tài khoản 157)
 * @param orgUnitId đơn vị quản lý kho: phạm vi quyền của thủ kho và đơn vị của bút toán
 * @param active    đang dùng ({@code ACTIVE})
 */
public record WarehouseInfo(UUID id, String code, WarehouseType type, UUID orgUnitId, boolean active) {}
