package vn.mep.inventory.internal.stock;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;

/** Đơn vị cơ sở của các mặt hàng sắp hiển thị: số lượng của kiểm kê, chuyển ô, lô khác gợi ý đều theo đơn vị này. */
@Component
public class BaseUnits {

    private final MasterDataApi masterData;

    BaseUnits(MasterDataApi masterData) {
        this.masterData = masterData;
    }

    @Transactional(readOnly = true)
    public Map<UUID, UUID> of(Collection<UUID> itemIds) {
        Map<UUID, UUID> units = new HashMap<>();
        masterData.items(new HashSet<>(itemIds)).forEach((id, item) -> units.put(id, item.baseUomId()));
        return units;
    }
}
