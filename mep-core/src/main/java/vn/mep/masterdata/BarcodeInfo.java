package vn.mep.masterdata;

import java.util.UUID;

/**
 * Mặt hàng và đơn vị tính mà một mã vạch đại diện ({@link MasterDataApi#barcode}).
 *
 * @param itemId id mặt hàng
 * @param uomId  đơn vị tính: mã trên thùng khác mã trên hộp
 */
public record BarcodeInfo(UUID itemId, UUID uomId) {}
