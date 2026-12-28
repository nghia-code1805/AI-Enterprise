package vn.mep.masterdata.internal.warehouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.org.OrgUnit;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Kho và vị trí trong kho (ADR 0028): kho thuộc đơn vị đang dùng, mã duy nhất, cây khu → kệ → ô, ngừng dùng từ dưới lên, và cách ly
 * tenant kể cả với khóa ngoại ghép của database.
 */
@MepIntegrationTest
class WarehouseIT {

    private static final String[] ALL = {
        "masterdata.org-unit:read", "masterdata.org-unit:create", "masterdata.org-unit:update",
        "masterdata.warehouse:read", "masterdata.warehouse:create", "masterdata.warehouse:update",
        "masterdata.location:read", "masterdata.location:create", "masterdata.location:update"
    };

    @Autowired
    WarehouseService warehouses;

    @Autowired
    LocationService locations;

    @Autowired
    OrgUnitService orgUnits;

    @Test
    void warehouseNeedsAnActiveOrgUnitAndAUniqueCode() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");

        Warehouse created = warehouse(tenant, "KHO1", factory.requireId());

        assertThat(created.getOrgUnitId()).isEqualTo(factory.requireId());
        assertThat(created.getStatus()).isEqualTo(MasterStatus.ACTIVE);
        assertCode(() -> warehouse(tenant, "KHO1", factory.requireId()), MasterDataErrorCode.CODE_TAKEN);
        assertCode(() -> warehouse(tenant, "KHO2", UUID.randomUUID()), MasterDataErrorCode.REFERENCE_INACTIVE);
        UUID other = TenantFixtures.newTenant();
        assertCode(() -> warehouse(other, "KHO3", factory.requireId()), MasterDataErrorCode.REFERENCE_INACTIVE);
    }

    @Test
    void anOrgUnitWithAnActiveWarehouseCannotBeDeactivatedUntilTheWarehouseIs() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");
        Warehouse warehouse = warehouse(tenant, "KHO1", factory.requireId());

        assertCode(() -> deactivateOrgUnit(tenant, factory), MasterDataErrorCode.IN_USE);

        setWarehouseStatus(tenant, warehouse, MasterStatus.INACTIVE);
        assertThat(deactivateOrgUnit(tenant, factory).getStatus()).isEqualTo(MasterStatus.INACTIVE);
        assertCode(
                () -> setWarehouseStatus(tenant, warehouse, MasterStatus.ACTIVE),
                MasterDataErrorCode.REFERENCE_INACTIVE);
    }

    @Test
    void locationsFormZoneRackBinAndRefuseWrongNestingAndForeignParents() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");
        Warehouse one = warehouse(tenant, "KHO1", factory.requireId());
        Warehouse two = warehouse(tenant, "KHO2", factory.requireId());
        Location zone = location(tenant, one, "A", LocationType.ZONE, null);
        Location rack = location(tenant, one, "A-01", LocationType.RACK, zone.requireId());
        Location bin = location(tenant, one, "A-01-01", LocationType.BIN, rack.requireId());
        Location looseBin = location(tenant, one, "A-O", LocationType.BIN, zone.requireId());

        assertThat(bin.getParentId()).isEqualTo(rack.requireId());
        assertThat(looseBin.getParentId()).isEqualTo(zone.requireId());
        assertCode(() -> location(tenant, one, "X1", LocationType.RACK, null), MasterDataErrorCode.PARENT_INVALID);
        assertCode(
                () -> location(tenant, one, "X2", LocationType.ZONE, zone.requireId()),
                MasterDataErrorCode.PARENT_INVALID);
        assertCode(
                () -> location(tenant, one, "X3", LocationType.RACK, bin.requireId()),
                MasterDataErrorCode.PARENT_INVALID);
        assertCode(
                () -> location(tenant, two, "X4", LocationType.RACK, zone.requireId()),
                MasterDataErrorCode.PARENT_INVALID);
        assertCode(
                () -> location(tenant, one, "X5", LocationType.RACK, UUID.randomUUID()),
                MasterDataErrorCode.PARENT_INVALID);
    }

    @Test
    void locationCodeIsUniquePerWarehouseNotPerTenant() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");
        Warehouse one = warehouse(tenant, "KHO1", factory.requireId());
        Warehouse two = warehouse(tenant, "KHO2", factory.requireId());
        location(tenant, one, "A", LocationType.ZONE, null);

        assertCode(() -> location(tenant, one, "A", LocationType.ZONE, null), MasterDataErrorCode.CODE_TAKEN);
        assertThat(location(tenant, two, "A", LocationType.ZONE, null).getWarehouseId())
                .isEqualTo(two.requireId());
        assertThat(as(
                        tenant,
                        () -> locations
                                .page(null, one.requireId(), null, PageRequest.of(0, 50))
                                .getTotalElements()))
                .isEqualTo(1);
        assertThat(as(
                        tenant,
                        () -> locations
                                .page(null, null, null, PageRequest.of(0, 50))
                                .getTotalElements()))
                .isEqualTo(2);
    }

    @Test
    void deactivationGoesBottomUp() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");
        Warehouse warehouse = warehouse(tenant, "KHO1", factory.requireId());
        Location zone = location(tenant, warehouse, "A", LocationType.ZONE, null);
        Location rack = location(tenant, warehouse, "A-01", LocationType.RACK, zone.requireId());

        assertCode(
                () -> setLocationStatus(tenant, zone, MasterStatus.INACTIVE), MasterDataErrorCode.HAS_ACTIVE_CHILDREN);
        assertCode(
                () -> setWarehouseStatus(tenant, warehouse, MasterStatus.INACTIVE),
                MasterDataErrorCode.HAS_ACTIVE_CHILDREN);

        setLocationStatus(tenant, rack, MasterStatus.INACTIVE);
        setLocationStatus(tenant, zone, MasterStatus.INACTIVE);
        setWarehouseStatus(tenant, warehouse, MasterStatus.INACTIVE);

        assertCode(
                () -> location(tenant, warehouse, "B", LocationType.ZONE, null),
                MasterDataErrorCode.REFERENCE_INACTIVE);
    }

    @Test
    void reactivatingAZoneInsideAnInactiveWarehouseIsRefused() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");
        Warehouse warehouse = warehouse(tenant, "KHO1", factory.requireId());
        Location zone = location(tenant, warehouse, "A", LocationType.ZONE, null);
        setLocationStatus(tenant, zone, MasterStatus.INACTIVE);
        setWarehouseStatus(tenant, warehouse, MasterStatus.INACTIVE);

        assertCode(() -> setLocationStatus(tenant, zone, MasterStatus.ACTIVE), MasterDataErrorCode.REFERENCE_INACTIVE);
    }

    @Test
    void codesIgnoreCaseAndLocationParentMustShareTheWarehouseInTheDatabase() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");
        Warehouse one = warehouse(tenant, "Kho-A", factory.requireId());
        Warehouse two = warehouse(tenant, "Kho-B", factory.requireId());
        Location zone = location(tenant, one, "Khu", LocationType.ZONE, null);

        assertCode(() -> warehouse(tenant, "KHO-A", factory.requireId()), MasterDataErrorCode.CODE_TAKEN);
        assertCode(() -> location(tenant, one, "KHU", LocationType.ZONE, null), MasterDataErrorCode.CODE_TAKEN);
        String crossWarehouseChild = "insert into md.location (id, tenant_id, warehouse_id, code, name, location_type,"
                + " parent_id, status, version, created_at, created_by, updated_at, updated_by) values"
                + " (gen_random_uuid(), '" + tenant + "', '" + two.requireId() + "', 'R', 'Kệ', 'RACK', '"
                + zone.requireId() + "', 'ACTIVE', 0, now(), gen_random_uuid(), now(), gen_random_uuid())";
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, tenant, crossWarehouseChild))
                .as("khóa ngoại ghép (tenant_id, warehouse_id, parent_id) chặn vị trí cha ở kho khác")
                .isEqualTo("23503");
    }

    @Test
    void anotherTenantSeesNoLocationAndCannotChangeIt() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        OrgUnit factory = factory(a, "NM1");
        Warehouse warehouse = warehouse(a, "KHO1", factory.requireId());
        Location zone = location(a, warehouse, "A", LocationType.ZONE, null);

        assertCode(() -> as(b, () -> locations.get(zone.requireId())), CommonErrorCode.NOT_FOUND);
        assertThat(as(
                        b,
                        () -> locations
                                .page(null, null, null, PageRequest.of(0, 50))
                                .getTotalElements()))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP, b, "select count(*) from md.location where id = '" + zone.requireId() + "'"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, b, "update md.location set name = 'X' where id = '" + zone.requireId() + "'"))
                .as("RLS khiến câu sửa không thấy dòng nào, không phải lỗi")
                .isEqualTo("OK");
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        a,
                        "select count(*) from md.location where id = '" + zone.requireId() + "' and name <> 'X'"))
                .isEqualTo(1);
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, a, "delete from md.location where id = '" + zone.requireId() + "'"))
                .isEqualTo("42501");
    }

    @Test
    void deactivatingAnOrgUnitRacingWithANewWarehouseNeverLeavesAnActiveWarehouseUnderAnInactiveUnit() {
        for (int r = 0; r < 5; r++) {
            int round = r;
            UUID tenant = TenantFixtures.newTenant();
            OrgUnit factory = factory(tenant, "NM" + round);
            AtomicInteger next = new AtomicInteger();

            Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (next.getAndIncrement() == 0) {
                    return deactivateOrgUnit(tenant, factory).requireId();
                }
                return warehouse(tenant, "KHO" + round, factory.requireId()).requireId();
            });

            assertThat(AsTenantUser.count(
                            MepPostgres.OWNER,
                            tenant,
                            "select count(*) from md.warehouse w join md.org_unit o on o.id = w.org_unit_id"
                                    + " where w.status = 'ACTIVE' and o.status = 'INACTIVE'"))
                    .as("vòng %d", round)
                    .isZero();
        }
    }

    @Test
    void deactivatingAWarehouseRacingWithANewLocationNeverLeavesAnActiveLocationInAnInactiveWarehouse() {
        for (int r = 0; r < 5; r++) {
            int round = r;
            UUID tenant = TenantFixtures.newTenant();
            OrgUnit factory = factory(tenant, "NM" + round);
            Warehouse warehouse = warehouse(tenant, "KHO" + round, factory.requireId());
            AtomicInteger next = new AtomicInteger();

            Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (next.getAndIncrement() == 0) {
                    return setWarehouseStatus(tenant, warehouse, MasterStatus.INACTIVE)
                            .requireId();
                }
                return location(tenant, warehouse, "A", LocationType.ZONE, null).requireId();
            });

            assertThat(AsTenantUser.count(
                            MepPostgres.OWNER,
                            tenant,
                            "select count(*) from md.location l join md.warehouse w on w.id = l.warehouse_id"
                                    + " where l.status = 'ACTIVE' and w.status = 'INACTIVE'"))
                    .as("vòng %d", round)
                    .isZero();
        }
    }

    @Test
    void aWarehouseKeeperWritesLocationsOnlyInWarehousesOfTheirOwnOrgUnit() {
        UUID tenant = TenantFixtures.newTenant();
        UUID keeper = UUID.randomUUID();
        OrgUnit legal = as(
                tenant, () -> orgUnits.create("PN-S", "Pháp nhân", OrgUnitType.LEGAL_ENTITY, null, null, null, null));
        OrgUnit plantOne = as(
                tenant,
                () -> orgUnits.create("NM-S1", "Nhà máy 1", OrgUnitType.FACTORY, legal.requireId(), null, null, null));
        OrgUnit plantTwo = as(
                tenant,
                () -> orgUnits.create("NM-S2", "Nhà máy 2", OrgUnitType.FACTORY, legal.requireId(), null, null, null));
        OrgUnit workshop = as(
                tenant,
                () -> orgUnits.create(
                        "PX-S1", "Phân xưởng 1", OrgUnitType.WORKSHOP, plantOne.requireId(), null, null, null));
        Warehouse own = warehouse(tenant, "KHO-S1", plantOne.requireId());
        Warehouse underOwn = warehouse(tenant, "KHO-SPX", workshop.requireId());
        Warehouse other = warehouse(tenant, "KHO-S2", plantTwo.requireId());
        String[] keeperPermissions = {
            "masterdata.location:read", "masterdata.location:create", "masterdata.location:update"
        };

        // thủ kho được giao ở Nhà máy 1: ghi được ở kho của nhà máy và của đơn vị con, không ghi được ở nhà máy khác
        Location zone = AsTenantUser.callWithScopedGrants(
                tenant,
                keeper,
                plantOne.requireId(),
                () -> locations.create(own.requireId(), "A", "Khu A", LocationType.ZONE, null, null),
                keeperPermissions);
        AsTenantUser.callWithScopedGrants(
                tenant,
                keeper,
                plantOne.requireId(),
                () -> locations.create(underOwn.requireId(), "A", "Khu A", LocationType.ZONE, null, null),
                keeperPermissions);
        assertCode(
                () -> AsTenantUser.callWithScopedGrants(
                        tenant,
                        keeper,
                        plantOne.requireId(),
                        () -> locations.create(other.requireId(), "A", "Khu A", LocationType.ZONE, null, null),
                        keeperPermissions),
                CommonErrorCode.FORBIDDEN);

        // sửa vị trí của kho khác cũng bị chặn, kể cả khi biết id
        Location foreign = location(tenant, other, "B", LocationType.ZONE, null);
        assertCode(
                () -> AsTenantUser.callWithScopedGrants(
                        tenant,
                        keeper,
                        plantOne.requireId(),
                        () -> locations.update(
                                foreign.requireId(), foreign.getVersion(), "Đổi tên", null, MasterStatus.ACTIVE, null),
                        keeperPermissions),
                CommonErrorCode.FORBIDDEN);
        assertThat(AsTenantUser.callWithScopedGrants(
                                tenant,
                                keeper,
                                plantOne.requireId(),
                                () -> locations.update(
                                        zone.requireId(),
                                        zone.getVersion(),
                                        "Khu A (đổi)",
                                        null,
                                        MasterStatus.ACTIVE,
                                        null),
                                keeperPermissions)
                        .getName())
                .isEqualTo("Khu A (đổi)");

        // giao ở đơn vị con thì không với lên kho của đơn vị cha
        assertCode(
                () -> AsTenantUser.callWithScopedGrants(
                        tenant,
                        keeper,
                        workshop.requireId(),
                        () -> locations.create(own.requireId(), "C", "Khu C", LocationType.ZONE, null, null),
                        keeperPermissions),
                CommonErrorCode.FORBIDDEN);

        // giao toàn tenant thì ghi mọi kho; đọc không lọc theo phạm vi
        AsTenantUser.callWithScopedGrants(
                tenant,
                keeper,
                null,
                () -> locations.create(other.requireId(), "D", "Khu D", LocationType.ZONE, null, null),
                keeperPermissions);
        assertThat(AsTenantUser.callWithScopedGrants(
                        tenant,
                        keeper,
                        plantOne.requireId(),
                        () -> locations
                                .page(null, other.requireId(), null, org.springframework.data.domain.Pageable.unpaged())
                                .getTotalElements(),
                        keeperPermissions))
                .isEqualTo(2L);
    }

    @Test
    void permissionsAreCheckedForWarehousesAndLocations() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit factory = factory(tenant, "NM1");
        Warehouse warehouse = warehouse(tenant, "KHO1", factory.requireId());

        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> warehouses.create("K2", "K2", WarehouseType.STANDARD, factory.requireId(), null),
                        "masterdata.warehouse:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(tenant, () -> warehouses.get(warehouse.requireId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> locations.create(warehouse.requireId(), "A", "A", LocationType.ZONE, null, null),
                        "masterdata.location:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() ->
                        AsTenantUser.call(tenant, () -> locations.page(null, null, null, PageRequest.of(0, 5))))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theCompositeForeignKeyStopsALocationFromPointingAtAnotherTenantsWarehouse() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        OrgUnit factory = factory(a, "NM1");
        Warehouse warehouseOfA = warehouse(a, "KHO1", factory.requireId());
        String sql = "insert into md.location (id, tenant_id, warehouse_id, code, name, location_type, status, version,"
                + " created_at, created_by, updated_at, updated_by) values (gen_random_uuid(), '" + b + "', '"
                + warehouseOfA.requireId() + "', 'Z', 'Khu', 'ZONE', 'ACTIVE', 0, now(), gen_random_uuid(), now(),"
                + " gen_random_uuid())";

        assertThat(AsTenantUser.sqlState(MepPostgres.APP, b, sql))
                .as("khóa ngoại ghép (tenant_id, warehouse_id) chặn trỏ chéo tenant dù RLS không che khóa ngoại")
                .isEqualTo("23503");
        assertCode(() -> as(b, () -> warehouses.get(warehouseOfA.requireId())), CommonErrorCode.NOT_FOUND);
    }

    // ---------------------------------------------------------------- công cụ

    private OrgUnit factory(UUID tenant, String code) {
        OrgUnit legal = as(
                tenant,
                () -> orgUnits.create("PN-" + code, "Pháp nhân", OrgUnitType.LEGAL_ENTITY, null, null, null, null));
        return as(
                tenant,
                () -> orgUnits.create(
                        code, "Nhà máy " + code, OrgUnitType.FACTORY, legal.requireId(), null, null, null));
    }

    private OrgUnit deactivateOrgUnit(UUID tenant, OrgUnit unit) {
        return as(tenant, () -> {
            OrgUnit current = orgUnits.get(unit.requireId());
            return orgUnits.update(
                    current.requireId(),
                    current.getVersion(),
                    current.getName(),
                    current.getParentId(),
                    current.getTaxCode(),
                    null,
                    null,
                    MasterStatus.INACTIVE);
        });
    }

    private Warehouse warehouse(UUID tenant, String code, UUID orgUnitId) {
        return as(tenant, () -> warehouses.create(code, "Kho " + code, WarehouseType.STANDARD, orgUnitId, null));
    }

    private Warehouse setWarehouseStatus(UUID tenant, Warehouse warehouse, MasterStatus status) {
        return as(tenant, () -> {
            Warehouse current = warehouses.get(warehouse.requireId());
            return warehouses.update(
                    current.requireId(),
                    current.getVersion(),
                    current.getName(),
                    current.getOrgUnitId(),
                    current.getAddress(),
                    status);
        });
    }

    private Location location(UUID tenant, Warehouse warehouse, String code, LocationType type, UUID parent) {
        return as(tenant, () -> locations.create(warehouse.requireId(), code, "Vị trí " + code, type, parent, null));
    }

    private Location setLocationStatus(UUID tenant, Location location, MasterStatus status) {
        return as(tenant, () -> {
            Location current = locations.get(location.requireId());
            return locations.update(
                    current.requireId(), current.getVersion(), current.getName(), current.getParentId(), status, null);
        });
    }

    private static <T> T as(UUID tenant, Supplier<T> action) {
        return AsTenantUser.call(tenant, action, ALL);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
