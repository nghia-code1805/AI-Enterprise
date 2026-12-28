package vn.mep.masterdata.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.org.OrgUnit;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.uom.Uom;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.Location;
import vn.mep.masterdata.internal.warehouse.LocationService;
import vn.mep.masterdata.internal.warehouse.LocationType;
import vn.mep.masterdata.internal.warehouse.Warehouse;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Dữ liệu chủ báo thay đổi cho giao diện (ADR 0007, ADR 0017): mỗi lần tạo hoặc sửa cây tổ chức, đơn vị tính, kho và vị trí ghi
 * một dòng vào change feed (topic {@code md.org_unit}, {@code md.uom}, {@code md.warehouse}, {@code md.location}) cùng transaction
 * với bản ghi, và chỉ tenant của bản ghi thấy dòng đó. Đọc thẳng {@code plt.change_feed} bằng role ứng dụng (chịu RLS), vì thứ cần
 * ghim là việc service gọi {@code notifyChange} đúng topic và đúng id; đường {@code GET /api/updates} đã có test riêng
 * ({@code UpdatesApiIT}).
 */
@MepIntegrationTest
class MasterDataChangeFeedIT {

    private static final String[] ALL = {
        "masterdata.org-unit:read", "masterdata.org-unit:create", "masterdata.org-unit:update",
        "masterdata.uom:read", "masterdata.uom:create", "masterdata.uom:update",
        "masterdata.warehouse:read", "masterdata.warehouse:create", "masterdata.warehouse:update",
        "masterdata.location:read", "masterdata.location:create", "masterdata.location:update"
    };

    @Autowired
    OrgUnitService orgUnits;

    @Autowired
    UomService uoms;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    LocationService locations;

    @Test
    void orgUnitsUomsWarehousesAndLocationsAreAnnouncedOnCreateAndUpdate() {
        UUID tenant = TenantFixtures.newTenant();

        OrgUnit legal = as(
                tenant, () -> orgUnits.create("PN-CF", "Pháp nhân", OrgUnitType.LEGAL_ENTITY, null, null, null, null));
        assertThat(announced(tenant, "md.org_unit", legal.requireId())).isEqualTo(1);
        as(
                tenant,
                () -> orgUnits.update(
                        legal.requireId(),
                        legal.getVersion(),
                        "Pháp nhân đổi tên",
                        null,
                        null,
                        null,
                        null,
                        MasterStatus.ACTIVE));
        assertThat(announced(tenant, "md.org_unit", legal.requireId())).isEqualTo(2);

        Uom uom = as(tenant, () -> uoms.create("cai", "Cái", 0));
        assertThat(announced(tenant, "md.uom", uom.requireId())).isEqualTo(1);
        as(tenant, () -> uoms.update(uom.requireId(), uom.getVersion(), "Cái (đổi)", 0, MasterStatus.ACTIVE));
        assertThat(announced(tenant, "md.uom", uom.requireId())).isEqualTo(2);

        Warehouse warehouse =
                as(tenant, () -> warehouses.create("KHO-CF", "Kho", WarehouseType.STANDARD, legal.requireId(), null));
        assertThat(announced(tenant, "md.warehouse", warehouse.requireId())).isEqualTo(1);

        Location zone =
                as(tenant, () -> locations.create(warehouse.requireId(), "Z1", "Khu 1", LocationType.ZONE, null, null));
        assertThat(announced(tenant, "md.location", zone.requireId())).isEqualTo(1);
    }

    @Test
    void anotherTenantDoesNotSeeTheAnnouncement() {
        UUID tenant = TenantFixtures.newTenant();
        Uom uom = as(tenant, () -> uoms.create("kg", "Ki-lô-gam", 3));

        assertThat(announced(tenant, "md.uom", uom.requireId())).isEqualTo(1);
        assertThat(announced(TenantFixtures.TENANT_B, "md.uom", uom.requireId()))
                .isZero();
    }

    private static long announced(UUID tenant, String topic, UUID entityId) {
        return AsTenantUser.count(
                MepPostgres.APP,
                tenant,
                "select count(*) from plt.change_feed where topic = '" + topic + "' and entity_id = '" + entityId
                        + "'");
    }

    private static <T> T as(UUID tenant, Supplier<T> action) {
        return AsTenantUser.call(tenant, action, ALL);
    }
}
