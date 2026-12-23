package vn.mep.manufacturing.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;

/**
 * Sản xuất chặn ngừng dùng mặt hàng còn trên BOM đang dùng, là sản phẩm hoặc vật tư (thiết kế GĐ 3 mục 4). Đọc trong transaction của
 * người gọi. Lệnh sản xuất và kho của lệnh thêm vào đây cùng lát 1.
 */
@Component
class ManufacturingMasterDataUsage implements MasterDataUsage {

    private final JdbcClient jdbc;

    ManufacturingMasterDataUsage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> usages(MasterDataKind kind, UUID id, UsageCheck check) {
        if (check != UsageCheck.DEACTIVATE || kind != MasterDataKind.ITEM) {
            return List.of();
        }
        boolean used = Boolean.TRUE.equals(
                jdbc.sql("""
                        select exists (
                            select 1 from mfg.bom b where b.item_id = :id and b.status = 'ACTIVE'
                            union all
                            select 1 from mfg.bom_line l join mfg.bom b on b.id = l.bom_id
                            where l.item_id = :id and b.status = 'ACTIVE')
                        """).param("id", id).query(Boolean.class).single());
        return used ? List.of("Mặt hàng còn trên định mức vật tư (BOM) đang dùng.") : List.of();
    }
}
