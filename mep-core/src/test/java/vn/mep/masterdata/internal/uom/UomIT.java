package vn.mep.masterdata.internal.uom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/** Đơn vị tính {@code md.uom} (ADR 0028): mã duy nhất không phân biệt hoa thường, số lẻ, ngừng dùng, cách ly tenant, quyền. */
@MepIntegrationTest
class UomIT {

    private static final String[] ALL = {"masterdata.uom:read", "masterdata.uom:create", "masterdata.uom:update"};

    @Autowired
    UomService service;

    @Test
    void codeIsUniquePerTenantIgnoringCaseAndFreeInAnotherTenant() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        AsTenantUser.call(a, () -> service.create("kg", "Ki-lô-gam", 3), ALL);

        assertCode(
                () -> AsTenantUser.call(a, () -> service.create("KG", "Trùng", 0), ALL),
                MasterDataErrorCode.CODE_TAKEN);
        assertThat(AsTenantUser.call(b, () -> service.create("KG", "Ki-lô-gam", 3), ALL)
                        .getCode())
                .isEqualTo("KG");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        a,
                        "insert into md.uom (id, tenant_id, code, name, decimals, status, version, created_at, created_by,"
                                + " updated_at, updated_by) values (gen_random_uuid(), '" + a
                                + "', 'Kg', 'X', 0, 'ACTIVE', 0, now(), gen_random_uuid(), now(), gen_random_uuid())"))
                .as("chỉ mục duy nhất theo lower(code) chặn cả khi service bị vượt qua")
                .isEqualTo("23505");
    }

    @Test
    void updatesNameDecimalsAndStatusWithOptimisticLocking() {
        UUID tenant = TenantFixtures.newTenant();
        Uom created = AsTenantUser.call(tenant, () -> service.create("cai", "Cái", 0), ALL);

        Uom changed = AsTenantUser.call(
                tenant,
                () -> service.update(
                        created.requireId(), created.getVersion(), "Cái (chiếc)", 2, MasterStatus.INACTIVE),
                ALL);

        assertThat(changed.getDecimals()).isEqualTo(2);
        assertThat(changed.getStatus()).isEqualTo(MasterStatus.INACTIVE);
        assertCode(
                () -> AsTenantUser.call(
                        tenant,
                        () -> service.update(created.requireId(), created.getVersion(), "Cũ", 0, MasterStatus.ACTIVE),
                        ALL),
                CommonErrorCode.CONFLICT);
    }

    @Test
    void anotherTenantSeesNothingAndCannotChangeOrDeleteTheUnit() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        Uom mine = AsTenantUser.call(a, () -> service.create("hop", "Hộp", 0), ALL);

        assertCode(() -> AsTenantUser.call(b, () -> service.get(mine.requireId()), ALL), CommonErrorCode.NOT_FOUND);
        assertThat(AsTenantUser.call(
                        b, () -> service.page(null, null, PageRequest.of(0, 50)).getTotalElements(), ALL))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, b, "update md.uom set name = 'X' where id = '" + mine.requireId() + "'"))
                .isEqualTo("OK");
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        a,
                        "select count(*) from md.uom where id = '" + mine.requireId() + "' and name <> 'X'"))
                .isEqualTo(1);
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, a, "delete from md.uom where id = '" + mine.requireId() + "'"))
                .isEqualTo("42501");
    }

    @Test
    void permissionsAreCheckedAtTheService() {
        UUID tenant = TenantFixtures.newTenant();
        Uom uom = AsTenantUser.call(tenant, () -> service.create("m", "Mét", 2), ALL);

        assertThatThrownBy(() -> AsTenantUser.call(tenant, () -> service.create("x", "X", 0), "masterdata.uom:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(tenant, () -> service.get(uom.requireId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> service.update(uom.requireId(), uom.getVersion(), "Mét", 2, MasterStatus.ACTIVE),
                        "masterdata.uom:read",
                        "masterdata.uom:create"))
                .isInstanceOf(AccessDeniedException.class);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
