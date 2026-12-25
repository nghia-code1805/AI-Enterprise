package vn.mep.masterdata;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một vị trí của kho trong danh sách xếp theo đường đi lấy hàng ({@link MasterDataApi#storageLocations}).
 *
 * @param id     id vị trí
 * @param parentId vị trí cha; trống với khu
 * @param code   mã vị trí
 * @param name   tên vị trí
 * @param active đang dùng
 * @param bin    để được hàng: đang dùng và không có vị trí con đang dùng (kho chỉ khai tới kệ thì kệ là ô)
 */
public record StorageLocation(
        UUID id, @Nullable UUID parentId, String code, String name, boolean active, boolean bin) {}
