package vn.mep.masterdata.internal.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.uom.Uom;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Mặt hàng và quy đổi đơn vị tính (ADR 0028, lát 3): nhóm hạch toán mặc định, ràng buộc theo dõi/hạn dùng, trường không đổi sau
 * khi tạo, đơn vị tính đang được dùng không ngừng dùng được, hệ số quy đổi, cách ly tenant và quyền.
 */
@MepIntegrationTest
class ItemIT {

    private static final String[] ALL = {
        "masterdata.uom:read", "masterdata.uom:create", "masterdata.uom:update",
        "masterdata.item:read", "masterdata.item:create", "masterdata.item:update",
        "masterdata.uom-conversion:read", "masterdata.uom-conversion:create", "masterdata.uom-conversion:update"
    };

    @Autowired
    ItemService items;

    @Autowired
    UomConversionService conversions;

    @Autowired
    UomService uoms;

    @Test
    void theAccountingGroupDefaultsFromTheItemTypeAndCanBeChanged() {
        UUID tenant = TenantFixtures.newTenant();
        Uom kg = uom(tenant, "kg", 3);

        Item steel = create(tenant, "THEP", ItemType.RAW_MATERIAL, null, kg, ItemTracking.NONE, false, null);
        assertThat(steel.getAccountingGroup()).isEqualTo(AccountingGroup.RAW_MATERIAL);
        assertThat(steel.getStatus()).isEqualTo(MasterStatus.ACTIVE);
        assertThat(create(tenant, "BAN", ItemType.SEMI_FINISHED, null, kg, ItemTracking.NONE, false, null)
                        .getAccountingGroup())
                .isEqualTo(AccountingGroup.SEMI_FINISHED);
        assertThat(create(tenant, "SP", ItemType.FINISHED_GOOD, null, kg, ItemTracking.SERIAL, false, null)
                        .getAccountingGroup())
                .isEqualTo(AccountingGroup.FINISHED_GOODS);
        assertThat(create(tenant, "HH", ItemType.MERCHANDISE, null, kg, ItemTracking.NONE, false, null)
                        .getAccountingGroup())
                .isEqualTo(AccountingGroup.MERCHANDISE);
        assertThat(create(tenant, "CC", ItemType.TOOL, null, kg, ItemTracking.NONE, false, null)
                        .getAccountingGroup())
                .isEqualTo(AccountingGroup.TOOLS);
        assertThat(create(tenant, "DV", ItemType.SERVICE, null, kg, ItemTracking.NONE, false, null)
                        .getAccountingGroup())
                .isEqualTo(AccountingGroup.SERVICE);

        // chọn sẵn nhóm khi tạo, và sửa sau này
        Item chosen = create(
                tenant, "VATTU", ItemType.RAW_MATERIAL, AccountingGroup.TOOLS, kg, ItemTracking.NONE, false, null);
        assertThat(chosen.getAccountingGroup()).isEqualTo(AccountingGroup.TOOLS);
        Item changed = as(
                tenant,
                () -> items.update(
                        steel.requireId(),
                        steel.getVersion(),
                        "Thép tấm",
                        AccountingGroup.MERCHANDISE,
                        null,
                        MasterStatus.ACTIVE));
        assertThat(changed.getAccountingGroup()).isEqualTo(AccountingGroup.MERCHANDISE);
        assertThat(changed.getName()).isEqualTo("Thép tấm");
    }

    @Test
    void codeIsUniqueIgnoringCaseAndTrackingRulesAreEnforced() {
        UUID tenant = TenantFixtures.newTenant();
        Uom cai = uom(tenant, "cai", 0);
        create(tenant, "MH01", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, false, null);

        assertCode(
                () -> create(tenant, "mh01", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, false, null),
                MasterDataErrorCode.CODE_TAKEN);
        assertCode(
                () -> create(tenant, "DV1", ItemType.SERVICE, null, cai, ItemTracking.LOT, false, null),
                MasterDataErrorCode.ITEM_INVALID);
        assertCode(
                () -> create(tenant, "DV2", ItemType.SERVICE, null, cai, ItemTracking.NONE, true, null),
                MasterDataErrorCode.ITEM_INVALID);
        assertCode(
                () -> create(tenant, "HD1", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, true, null),
                MasterDataErrorCode.ITEM_INVALID);
        assertCode(
                () -> create(tenant, "HD2", ItemType.MERCHANDISE, null, cai, ItemTracking.SERIAL, true, null),
                MasterDataErrorCode.ITEM_INVALID);
        assertCode(
                () -> create(tenant, "HD3", ItemType.MERCHANDISE, null, cai, ItemTracking.LOT, false, 30),
                MasterDataErrorCode.ITEM_INVALID);
        Item milk = create(tenant, "SUA", ItemType.MERCHANDISE, null, cai, ItemTracking.LOT, true, 180);
        assertThat(milk.isHasExpiry()).isTrue();
        assertThat(milk.getShelfLifeDays()).isEqualTo(180);

        // sửa số ngày hạn dùng được, nhưng không thêm hạn dùng cho mặt hàng không có
        Item changed = as(
                tenant,
                () -> items.update(
                        milk.requireId(),
                        milk.getVersion(),
                        "Sữa",
                        AccountingGroup.MERCHANDISE,
                        90,
                        MasterStatus.ACTIVE));
        assertThat(changed.getShelfLifeDays()).isEqualTo(90);
        Item plain = create(tenant, "MH02", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, false, null);
        assertCode(
                () -> as(
                        tenant,
                        () -> items.update(
                                plain.requireId(),
                                plain.getVersion(),
                                "X",
                                AccountingGroup.MERCHANDISE,
                                30,
                                MasterStatus.ACTIVE)),
                MasterDataErrorCode.ITEM_INVALID);
    }

    @Test
    void anItemNeedsAnActiveUomAndAUomInUseCannotBeDeactivated() {
        UUID tenant = TenantFixtures.newTenant();
        Uom kg = uom(tenant, "kg", 3);
        Uom box = uom(tenant, "hop", 0);

        assertCode(
                () -> as(
                        tenant,
                        () -> items.create(
                                "X",
                                "X",
                                ItemType.MERCHANDISE,
                                null,
                                UUID.randomUUID(),
                                ItemTracking.NONE,
                                false,
                                null)),
                MasterDataErrorCode.REFERENCE_INACTIVE);

        Item item = create(tenant, "VT", ItemType.RAW_MATERIAL, null, kg, ItemTracking.NONE, false, null);
        assertCode(() -> setUomStatus(tenant, kg, MasterStatus.INACTIVE), MasterDataErrorCode.IN_USE);

        // đơn vị chỉ dùng làm quy đổi cũng giữ không cho ngừng dùng
        UomConversion conversion =
                as(tenant, () -> conversions.create(item.requireId(), box.requireId(), new BigDecimal("12")));
        assertCode(() -> setUomStatus(tenant, box, MasterStatus.INACTIVE), MasterDataErrorCode.IN_USE);

        as(
                tenant,
                () -> conversions.update(
                        item.requireId(), conversion.requireId(), conversion.getVersion(), MasterStatus.INACTIVE));
        Uom boxOff = setUomStatus(tenant, box, MasterStatus.INACTIVE);
        assertThat(boxOff.getStatus()).isEqualTo(MasterStatus.INACTIVE);
        assertCode(
                () -> as(tenant, () -> conversions.create(item.requireId(), box.requireId(), BigDecimal.TEN)),
                MasterDataErrorCode.REFERENCE_INACTIVE);
        assertCode(
                () -> create(tenant, "VT2", ItemType.RAW_MATERIAL, null, boxOff, ItemTracking.NONE, false, null),
                MasterDataErrorCode.REFERENCE_INACTIVE);

        // ngừng dùng mặt hàng rồi thì đơn vị cơ sở ngừng dùng được; bật lại mặt hàng khi đơn vị đã tắt bị từ chối
        Item off = as(
                tenant,
                () -> items.update(
                        item.requireId(),
                        item.getVersion(),
                        "VT",
                        AccountingGroup.RAW_MATERIAL,
                        null,
                        MasterStatus.INACTIVE));
        Uom kgOff = setUomStatus(tenant, kg, MasterStatus.INACTIVE);
        assertCode(
                () -> as(
                        tenant,
                        () -> items.update(
                                off.requireId(),
                                off.getVersion(),
                                "VT",
                                AccountingGroup.RAW_MATERIAL,
                                null,
                                MasterStatus.ACTIVE)),
                MasterDataErrorCode.REFERENCE_INACTIVE);
        assertThat(kgOff.getStatus()).isEqualTo(MasterStatus.INACTIVE);
    }

    @Test
    void conversionsHaveAPositiveFactorAndOneActiveRowPerUnit() {
        UUID tenant = TenantFixtures.newTenant();
        Uom cai = uom(tenant, "cai", 0);
        Uom thung = uom(tenant, "thung", 0);
        Item item = create(tenant, "BU", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, false, null);
        UUID itemId = item.requireId();

        assertCode(
                () -> as(tenant, () -> conversions.create(itemId, thung.requireId(), BigDecimal.ZERO)),
                MasterDataErrorCode.CONVERSION_INVALID);
        assertCode(
                () -> as(tenant, () -> conversions.create(itemId, thung.requireId(), new BigDecimal("-1"))),
                MasterDataErrorCode.CONVERSION_INVALID);
        assertCode(
                () -> as(tenant, () -> conversions.create(itemId, thung.requireId(), new BigDecimal("1.0000001"))),
                MasterDataErrorCode.CONVERSION_INVALID);
        assertCode(
                () -> as(tenant, () -> conversions.create(itemId, cai.requireId(), BigDecimal.TEN)),
                MasterDataErrorCode.CONVERSION_INVALID);

        UomConversion crate = as(tenant, () -> conversions.create(itemId, thung.requireId(), new BigDecimal("24")));
        assertThat(crate.getFactor()).isEqualByComparingTo("24");
        assertThat(crate.getFactor().scale()).isEqualTo(6);
        assertCode(
                () -> as(tenant, () -> conversions.create(itemId, thung.requireId(), new BigDecimal("12"))),
                MasterDataErrorCode.CODE_TAKEN);

        // đổi hệ số = ngừng dùng dòng cũ rồi thêm dòng mới; lịch sử còn nguyên
        UomConversion off = as(
                tenant, () -> conversions.update(itemId, crate.requireId(), crate.getVersion(), MasterStatus.INACTIVE));
        UomConversion newer = as(tenant, () -> conversions.create(itemId, thung.requireId(), new BigDecimal("12.5")));
        assertThat(newer.getFactor()).isEqualByComparingTo("12.5");
        assertCode(
                () -> as(
                        tenant,
                        () -> conversions.update(itemId, off.requireId(), off.getVersion(), MasterStatus.ACTIVE)),
                MasterDataErrorCode.CODE_TAKEN);
        assertThat(as(tenant, () -> conversions.page(itemId, Pageable.unpaged()).getTotalElements()))
                .isEqualTo(2L);

        // quy đổi của mặt hàng khác không đọc hay sửa được qua đường của mặt hàng này
        Item other = create(tenant, "KHAC", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, false, null);
        assertThatThrownBy(() -> as(tenant, () -> conversions.get(other.requireId(), newer.requireId())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-NOT-FOUND"));

        // mặt hàng đã ngừng dùng không nhận thêm quy đổi
        Item inactive = as(
                tenant,
                () -> items.update(
                        itemId, item.getVersion(), "BU", AccountingGroup.MERCHANDISE, null, MasterStatus.INACTIVE));
        assertThat(inactive.getStatus()).isEqualTo(MasterStatus.INACTIVE);
        Uom lon = uom(tenant, "lon", 0);
        assertCode(
                () -> as(tenant, () -> conversions.create(itemId, lon.requireId(), BigDecimal.TEN)),
                MasterDataErrorCode.REFERENCE_INACTIVE);
    }

    @Test
    void anotherTenantSeesNothingAndCannotUseTheUom() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        Uom kg = uom(a, "kg", 3);
        Item item = create(a, "RIENG", ItemType.MERCHANDISE, null, kg, ItemTracking.NONE, false, null);

        assertThat(as(b, () -> items.page(null, null, null, Pageable.unpaged()).getTotalElements()))
                .isZero();
        assertThatThrownBy(() -> as(b, () -> items.get(item.requireId()))).isInstanceOf(BusinessException.class);
        assertCode(
                () -> as(
                        b,
                        () -> items.create(
                                "X", "X", ItemType.MERCHANDISE, null, kg.requireId(), ItemTracking.NONE, false, null)),
                MasterDataErrorCode.REFERENCE_INACTIVE);
        // khóa ngoại ghép chặn trỏ chéo tenant ở database
        UUID tenantB = b;
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenantB,
                        "insert into md.item (id, tenant_id, code, name, item_type, accounting_group, base_uom_id, tracking,"
                                + " has_expiry, status, version, created_at, created_by, updated_at, updated_by) values"
                                + " (gen_random_uuid(), '" + tenantB + "', 'CHEO', 'X', 'MERCHANDISE', 'MERCHANDISE', '"
                                + kg.requireId() + "', 'NONE', false, 'ACTIVE', 0, now(),"
                                + " gen_random_uuid(), now(), gen_random_uuid())"))
                .isEqualTo("23503");
    }

    @Test
    void serviceItemsAndTheServiceGroupGoTogether() {
        UUID tenant = TenantFixtures.newTenant();
        Uom cai = uom(tenant, "lan", 0);

        assertCode(
                () -> create(
                        tenant,
                        "DV1",
                        ItemType.SERVICE,
                        AccountingGroup.RAW_MATERIAL,
                        cai,
                        ItemTracking.NONE,
                        false,
                        null),
                MasterDataErrorCode.ITEM_INVALID);
        assertCode(
                () -> create(
                        tenant,
                        "HH1",
                        ItemType.MERCHANDISE,
                        AccountingGroup.SERVICE,
                        cai,
                        ItemTracking.NONE,
                        false,
                        null),
                MasterDataErrorCode.ITEM_INVALID);
        Item service = create(tenant, "DV2", ItemType.SERVICE, null, cai, ItemTracking.NONE, false, null);
        assertCode(
                () -> as(
                        tenant,
                        () -> items.update(
                                service.requireId(),
                                service.getVersion(),
                                "X",
                                AccountingGroup.MERCHANDISE,
                                null,
                                MasterStatus.ACTIVE)),
                MasterDataErrorCode.ITEM_INVALID);
        Item goods = create(tenant, "HH2", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, false, null);
        assertCode(
                () -> as(
                        tenant,
                        () -> items.update(
                                goods.requireId(),
                                goods.getVersion(),
                                "X",
                                AccountingGroup.SERVICE,
                                null,
                                MasterStatus.ACTIVE)),
                MasterDataErrorCode.ITEM_INVALID);
        // và database giữ cùng luật dù ghi bằng SQL thuần
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        "insert into md.item (id, tenant_id, code, name, item_type, accounting_group, base_uom_id, tracking,"
                                + " has_expiry, status, version, created_at, created_by, updated_at, updated_by) values"
                                + " (gen_random_uuid(), '" + tenant + "', 'SQL1', 'X', 'MERCHANDISE', 'SERVICE', '"
                                + cai.requireId() + "', 'NONE', false, 'ACTIVE', 0, now(), gen_random_uuid(), now(),"
                                + " gen_random_uuid())"))
                .isEqualTo("23514");
    }

    @Test
    void conversionsAreIsolatedBetweenTenants() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        Uom cai = uom(a, "cai", 0);
        Uom thung = uom(a, "thung", 0);
        Item item = create(a, "CHUNG", ItemType.MERCHANDISE, null, cai, ItemTracking.NONE, false, null);
        UomConversion conversion =
                as(a, () -> conversions.create(item.requireId(), thung.requireId(), new BigDecimal("6")));

        assertThatThrownBy(() -> as(b, () -> conversions.page(item.requireId(), Pageable.unpaged())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-NOT-FOUND"));
        assertThatThrownBy(() -> as(b, () -> conversions.get(item.requireId(), conversion.requireId())))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> as(
                        b,
                        () -> conversions.update(
                                item.requireId(),
                                conversion.requireId(),
                                conversion.getVersion(),
                                MasterStatus.INACTIVE)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> as(b, () -> conversions.create(item.requireId(), thung.requireId(), BigDecimal.TEN)))
                .isInstanceOf(BusinessException.class);
        assertThat(AsTenantUser.count(MepPostgres.APP, b, "select count(*) from md.uom_conversion"))
                .isZero();
        assertThat(AsTenantUser.count(MepPostgres.APP, a, "select count(*) from md.uom_conversion"))
                .isEqualTo(1L);
        // khóa ngoại ghép chặn dòng của B trỏ vào mặt hàng và đơn vị của A
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        b,
                        "insert into md.uom_conversion (id, tenant_id, item_id, uom_id, factor, status, version, created_at,"
                                + " created_by, updated_at, updated_by) values (gen_random_uuid(), '" + b + "', '"
                                + item.requireId() + "', '" + thung.requireId()
                                + "', 2, 'ACTIVE', 0, now(), gen_random_uuid(), now(), gen_random_uuid())"))
                .isEqualTo("23503");
        // ngừng dùng đơn vị của B không bị đếm lẫn mặt hàng của A (câu đếm của UomService đi qua RLS)
        Uom bUom = uom(b, "cai", 0);
        assertThat(setUomStatus(b, bUom, MasterStatus.INACTIVE).getStatus()).isEqualTo(MasterStatus.INACTIVE);
    }

    @Test
    void deactivatingAUomRacingWithItsFirstUsersNeverLeavesAnActiveUserOfAnInactiveUom() {
        for (int r = 0; r < 5; r++) {
            int round = r;
            UUID tenant = TenantFixtures.newTenant();
            Uom base = uom(tenant, "co-so" + round, 0);
            Uom other = uom(tenant, "khac" + round, 0);
            Item holder =
                    create(tenant, "GIU" + round, ItemType.MERCHANDISE, null, base, ItemTracking.NONE, false, null);

            // đơn vị cơ sở của mặt hàng mới ↔ ngừng dùng đơn vị
            AtomicInteger next = new AtomicInteger();
            Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (next.getAndIncrement() == 0) {
                    return setUomStatus(tenant, other, MasterStatus.INACTIVE).requireId();
                }
                return create(tenant, "MOI" + round, ItemType.MERCHANDISE, null, other, ItemTracking.NONE, false, null)
                        .requireId();
            });
            assertThat(AsTenantUser.count(
                            MepPostgres.OWNER,
                            tenant,
                            "select count(*) from md.item i join md.uom u on u.id = i.base_uom_id"
                                    + " where i.status = 'ACTIVE' and u.status = 'INACTIVE'"))
                    .as("mặt hàng, vòng %d", round)
                    .isZero();

            // quy đổi mới ↔ ngừng dùng đơn vị quy đổi
            Uom pack = uom(tenant, "goi" + round, 0);
            AtomicInteger second = new AtomicInteger();
            Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (second.getAndIncrement() == 0) {
                    return setUomStatus(tenant, pack, MasterStatus.INACTIVE).requireId();
                }
                return as(tenant, () -> conversions.create(holder.requireId(), pack.requireId(), BigDecimal.TEN))
                        .requireId();
            });
            assertThat(AsTenantUser.count(
                            MepPostgres.OWNER,
                            tenant,
                            "select count(*) from md.uom_conversion c join md.uom u on u.id = c.uom_id"
                                    + " where c.status = 'ACTIVE' and u.status = 'INACTIVE'"))
                    .as("quy đổi, vòng %d", round)
                    .isZero();
        }
    }

    @Test
    void permissionsAreCheckedAtTheService() {
        UUID tenant = TenantFixtures.newTenant();
        Uom kg = uom(tenant, "kg", 3);
        Item item = create(tenant, "QUYEN", ItemType.MERCHANDISE, null, kg, ItemTracking.NONE, false, null);

        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant, () -> items.page(null, null, null, Pageable.unpaged()), "masterdata.uom:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> items.create(
                                "Q2", "Q", ItemType.MERCHANDISE, null, kg.requireId(), ItemTracking.NONE, false, null),
                        "masterdata.item:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> conversions.create(item.requireId(), UUID.randomUUID(), BigDecimal.TEN),
                        "masterdata.item:create"))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(AsTenantUser.call(tenant, () -> items.get(item.requireId()), "masterdata.item:read")
                        .getCode())
                .isEqualTo("QUYEN");
    }

    @Test
    void theDatabaseKeepsItemRulesConsistent() {
        UUID tenant = TenantFixtures.newTenant();
        Uom kg = uom(tenant, "kg", 3);
        String uom = kg.requireId().toString();
        assertThat(insertItem(tenant, uom, "MERCHANDISE", "NONE", "false", "null"))
                .isEqualTo("OK");
        assertThat(insertItem(tenant, uom, "SERVICE", "LOT", "false", "null"))
                .as("dịch vụ không theo dõi")
                .isEqualTo("23514");
        assertThat(insertItem(tenant, uom, "MERCHANDISE", "SERIAL", "true", "null"))
                .as("hạn dùng cần theo lô")
                .isEqualTo("23514");
        assertThat(insertItem(tenant, uom, "MERCHANDISE", "LOT", "false", "30"))
                .as("số ngày cần có hạn dùng")
                .isEqualTo("23514");
        assertThat(insertItem(tenant, uom, "MERCHANDISE", "LOT", "true", "0"))
                .as("số ngày dương")
                .isEqualTo("23514");
        assertThat(insertItem(tenant, uom, "LOAI_LA", "NONE", "false", "null"))
                .as("loại ngoài danh sách")
                .isEqualTo("23514");
    }

    private static String insertItem(
            UUID tenant, String uom, String type, String tracking, String expiry, String shelfLife) {
        return AsTenantUser.sqlState(
                MepPostgres.APP,
                tenant,
                "insert into md.item (id, tenant_id, code, name, item_type, accounting_group, base_uom_id, tracking, has_expiry,"
                        + " shelf_life_days, status, version, created_at, created_by, updated_at, updated_by) values"
                        + " (gen_random_uuid(), '" + tenant + "', 'DB-" + UUID.randomUUID() + "', 'X', '" + type
                        + "', 'MERCHANDISE', '" + uom + "', '" + tracking + "', " + expiry + ", " + shelfLife
                        + ", 'ACTIVE', 0, now(), gen_random_uuid(), now(), gen_random_uuid())");
    }

    // ---------------------------------------------------------------- tiện ích

    private Uom uom(UUID tenant, String code, int decimals) {
        return as(tenant, () -> uoms.create(code, "Đơn vị " + code, decimals));
    }

    private Uom setUomStatus(UUID tenant, Uom uom, MasterStatus status) {
        return as(tenant, () -> {
            Uom current = uoms.get(uom.requireId());
            return uoms.update(
                    current.requireId(), current.getVersion(), current.getName(), current.getDecimals(), status);
        });
    }

    private Item create(
            UUID tenant,
            String code,
            ItemType type,
            AccountingGroup group,
            Uom uom,
            ItemTracking tracking,
            boolean hasExpiry,
            Integer shelfLifeDays) {
        return as(
                tenant,
                () -> items.create(
                        code, "Mặt hàng " + code, type, group, uom.requireId(), tracking, hasExpiry, shelfLifeDays));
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
