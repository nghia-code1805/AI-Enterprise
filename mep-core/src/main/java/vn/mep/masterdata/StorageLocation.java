package vn.mep.masterdata;

import java.util.UUID;

/**
 * Một vị trí của kho trong danh sách xếp theo đường đi lấy hàng ({@link MasterDataApi#storageLocations}).
 *
 * @param id     id vị trí
 * @param code   mã vị trí
 * @param active đang dùng
 * @param bin    để được hàng: đang dùng và không có vị trí con đang dùng (kho chỉ khai tới kệ thì kệ là ô)
 */
public record StorageLocation(UUID id, String code, boolean active, boolean bin) {}
