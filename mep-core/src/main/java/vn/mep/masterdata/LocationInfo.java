package vn.mep.masterdata;

import java.util.UUID;

/**
 * Vị trí trong kho như module khác cần biết (ADR 0028, GĐ 2).
 *
 * @param id          id vị trí
 * @param warehouseId kho chứa vị trí
 * @param code        mã vị trí
 * @param active      đang dùng ({@code ACTIVE})
 */
public record LocationInfo(UUID id, UUID warehouseId, String code, boolean active) {}
