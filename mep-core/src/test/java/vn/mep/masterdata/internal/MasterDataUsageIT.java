package vn.mep.masterdata.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage.UsageCheck;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.Item;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.Customer;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.Location;
import vn.mep.masterdata.internal.warehouse.LocationService;
import vn.mep.masterdata.internal.warehouse.LocationType;
import vn.mep.masterdata.internal.warehouse.Warehouse;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.sample.MasterDataUsageProbe;

/**
 * Cổng {@code MasterDataUsage} (GĐ 2, thiết kế mục 2.6, 2.7): module khác báo một bản ghi dữ liệu chủ đang được dùng (tồn kho,
 * chứng từ chưa xong) thì ngừng dùng khách hàng, nhà cung cấp, mặt hàng, kho, vị trí và đổi nhóm hạch toán của mặt hàng bị
 * {@code 409 MEP-MD-IN-USE}, mỗi lý do một dòng {@code errors[]}; hết lý do thì làm được. Bản ghi do {@link MasterDataUsageProbe}
 * đánh dấu.
 */
@MepIntegrationTest
class MasterDataUsageIT {

    private static final String[] ALL = {
        "masterdata.customer:read",
        "masterdata.customer:create",
        "masterdata.customer:update",
        "masterdata.customer:approve",
        "masterdata.supplier:read",
        "masterdata.supplier:create",
        "masterdata.supplier:update",
        "masterdata.supplier:approve",
        "masterdata.uom:read",
        "masterdata.uom:create",
        "masterdata.item:read",
        "masterdata.item:create",
        "masterdata.item:update",
        "masterdata.warehouse:read",
        "masterdata.warehouse:create",
        "masterdata.warehouse:update",
        "masterdata.location:read",
        "masterdata.location:create",
        "masterdata.location:update"
    };

    @Autowired
    MasterDataUsageProbe probe;

    @Autowired
    CustomerService customers;

    @Autowired
    SupplierService suppliers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    LocationService locations;

    @Test
    void partnersInUseCannotBeDeactivated() {
        UUID tenant = TenantFixtures.newTenant();
        Customer draftCustomer = as(tenant, () -> customers.create("SD-KH1", "Khách đang dùng", null, null, 30));
        Customer customer = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> customers.approve(draftCustomer.requireId(), draftCustomer.getVersion()),
                ALL);
        probe.mark(
                MasterDataKind.CUSTOMER,
                customer.requireId(),
                UsageCheck.DEACTIVATE,
                "Còn đơn bán DH-2026-000001 chưa giao xong",
                "Còn công nợ phải thu 5.000.000");

        assertThatThrownBy(() -> as(tenant, () -> customers.deactivate(customer.requireId(), customer.getVersion())))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(MasterDataErrorCode.IN_USE);
                    assertThat(e.violations())
                            .extracting(FieldViolation::field, FieldViolation::message)
                            .containsExactly(
                                    tuple("status", "Còn đơn bán DH-2026-000001 chưa giao xong"),
                                    tuple("status", "Còn công nợ phải thu 5.000.000"));
                });
        probe.clear(MasterDataKind.CUSTOMER, customer.requireId(), UsageCheck.DEACTIVATE);
        assertThat(as(tenant, () -> customers.deactivate(customer.requireId(), customer.getVersion()))
                        .getStatus()
                        .name())
                .isEqualTo("INACTIVE");

        vn.mep.masterdata.internal.partner.Supplier draftSupplier =
                as(tenant, () -> suppliers.create("SD-NCC1", "NCC đang dùng", null, null, 30, null));
        vn.mep.masterdata.internal.partner.Supplier supplier = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> suppliers.approve(draftSupplier.requireId(), draftSupplier.getVersion()),
                ALL);
        probe.mark(MasterDataKind.SUPPLIER, supplier.requireId(), UsageCheck.DEACTIVATE, "Còn đơn mua đang mở");
        assertInUse(() -> as(tenant, () -> suppliers.deactivate(supplier.requireId(), supplier.getVersion())));
    }

    @Test
    void anItemInUseKeepsItsStatusAndAccountingGroup() {
        UUID tenant = TenantFixtures.newTenant();
        UUID uom = as(tenant, () -> uoms.create("cai", "Cái", 0)).requireId();
        Item item = as(
                tenant,
                () -> items.create(
                        "SD-MH1", "Ghế G01", ItemType.FINISHED_GOOD, null, uom, ItemTracking.NONE, false, null));
        probe.mark(MasterDataKind.ITEM, item.requireId(), UsageCheck.DEACTIVATE, "Còn tồn 5 cái ở kho KHO1");
        probe.mark(MasterDataKind.ITEM, item.requireId(), UsageCheck.CHANGE_ACCOUNTING_GROUP, "Đã có phiếu kho");

        assertInUse(() -> as(
                tenant,
                () -> items.update(
                        item.requireId(),
                        item.getVersion(),
                        item.getName(),
                        item.getAccountingGroup(),
                        null,
                        MasterStatus.INACTIVE)));
        assertThatThrownBy(() -> as(
                        tenant,
                        () -> items.update(
                                item.requireId(),
                                item.getVersion(),
                                item.getName(),
                                AccountingGroup.MERCHANDISE,
                                null,
                                MasterStatus.ACTIVE)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(MasterDataErrorCode.IN_USE);
                    assertThat(e.violations()).extracting(FieldViolation::field).containsExactly("accountingGroup");
                });
        // đổi tên vẫn được: chỉ nhóm hạch toán và trạng thái bị chặn
        Item renamed = as(
                tenant,
                () -> items.update(
                        item.requireId(),
                        item.getVersion(),
                        "Ghế G01 khung gỗ",
                        item.getAccountingGroup(),
                        null,
                        MasterStatus.ACTIVE));
        assertThat(renamed.getName()).isEqualTo("Ghế G01 khung gỗ");

        probe.clear(MasterDataKind.ITEM, item.requireId(), UsageCheck.CHANGE_ACCOUNTING_GROUP);
        Item regrouped = as(
                tenant,
                () -> items.update(
                        renamed.requireId(),
                        renamed.getVersion(),
                        renamed.getName(),
                        AccountingGroup.MERCHANDISE,
                        null,
                        MasterStatus.ACTIVE));
        assertThat(regrouped.getAccountingGroup()).isEqualTo(AccountingGroup.MERCHANDISE);
    }

    @Test
    void aWarehouseOrLocationInUseCannotBeDeactivated() {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Warehouse warehouse =
                as(tenant, () -> warehouses.create("SD-KHO1", "Kho đang dùng", WarehouseType.STANDARD, orgUnit, null));
        Location location = as(
                tenant, () -> locations.create(warehouse.requireId(), "SD-A", "Khu A", LocationType.ZONE, null, null));
        probe.mark(MasterDataKind.LOCATION, location.requireId(), UsageCheck.DEACTIVATE, "Còn tồn ở vị trí");
        // kho có vị trí đang dùng bị chặn trước bằng HAS_ACTIVE_CHILDREN, nên thử ở một kho chưa có vị trí
        Warehouse empty = as(
                tenant, () -> warehouses.create("SD-KHO2", "Kho trống vị trí", WarehouseType.STANDARD, orgUnit, null));
        probe.mark(MasterDataKind.WAREHOUSE, empty.requireId(), UsageCheck.DEACTIVATE, "Còn tồn ở kho");

        assertInUse(() -> as(
                tenant,
                () -> locations.update(
                        location.requireId(),
                        location.getVersion(),
                        location.getName(),
                        null,
                        MasterStatus.INACTIVE,
                        null)));
        assertInUse(() -> as(
                tenant,
                () -> warehouses.update(
                        empty.requireId(), empty.getVersion(), empty.getName(), orgUnit, null, MasterStatus.INACTIVE)));
    }

    private static void assertInUse(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(MasterDataErrorCode.IN_USE);
            assertThat(e.violations()).isNotEmpty();
        });
    }

    private static <T> T as(UUID tenant, Supplier<T> action) {
        return AsTenantUser.call(tenant, action, ALL);
    }
}
