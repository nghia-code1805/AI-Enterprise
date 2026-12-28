package vn.mep.masterdata.internal.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Cây tổ chức {@code md.org_unit} (ADR 0028) ở tầng service và database: loại cha–con, mã duy nhất, chu trình, ngừng dùng, cách
 * ly tenant, quyền, khóa lạc quan và tranh chấp đồng thời. Mỗi test dùng tenant riêng.
 */
@MepIntegrationTest
class OrgUnitIT {

    private static final String[] ALL = {
        "masterdata.org-unit:read", "masterdata.org-unit:create", "masterdata.org-unit:update"
    };

    @Autowired
    OrgUnitService service;

    @Autowired
    MasterDataApi masterData;

    @Autowired
    OrgUnitDirectory directory;

    @Test
    void buildsTheTreeFromLegalEntityDownToWorkshop() {
        UUID tenant = TenantFixtures.newTenant();

        OrgUnit legal = create(tenant, "PN1", OrgUnitType.LEGAL_ENTITY, null, "0101234567");
        OrgUnit branch = create(tenant, "CN1", OrgUnitType.BRANCH, legal.requireId(), null);
        OrgUnit factory = create(tenant, "NM1", OrgUnitType.FACTORY, branch.requireId(), null);
        OrgUnit workshop = create(tenant, "PX1", OrgUnitType.WORKSHOP, factory.requireId(), null);
        OrgUnit cost = create(tenant, "CP1", OrgUnitType.COST_CENTER, workshop.requireId(), null);

        assertThat(cost.getParentId()).isEqualTo(workshop.requireId());
        assertThat(legal.getTaxCode()).isEqualTo("0101234567");
        assertThat(as(
                        tenant,
                        () -> service.page(null, null, PageRequest.of(0, 50)).getTotalElements()))
                .isEqualTo(5);
    }

    @Test
    void typeMustFitUnderItsParentAndRootsHaveNone() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit legal = create(tenant, "PN", OrgUnitType.LEGAL_ENTITY, null, null);
        OrgUnit branch = create(tenant, "CN", OrgUnitType.BRANCH, legal.requireId(), null);

        assertCode(
                () -> create(tenant, "PX", OrgUnitType.WORKSHOP, branch.requireId(), null),
                MasterDataErrorCode.PARENT_INVALID);
        assertCode(
                () -> create(tenant, "PN2", OrgUnitType.LEGAL_ENTITY, legal.requireId(), null),
                MasterDataErrorCode.PARENT_INVALID);
        assertCode(() -> create(tenant, "CN2", OrgUnitType.BRANCH, null, null), MasterDataErrorCode.PARENT_INVALID);
        assertCode(
                () -> create(tenant, "CN3", OrgUnitType.BRANCH, UUID.randomUUID(), null),
                MasterDataErrorCode.REFERENCE_INACTIVE);
        assertCode(
                () -> create(tenant, "CN4", OrgUnitType.BRANCH, legal.requireId(), "0101234567"),
                CommonErrorCode.VALIDATION);
    }

    @Test
    void addressAndPhoneBelongToLegalEntitiesAndBranchesOnly() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit legal = as(
                tenant,
                () -> service.create("PN", "Công ty", OrgUnitType.LEGAL_ENTITY, null, "0101234567", "Hà Nội", "024 1"));
        OrgUnit branch = as(
                tenant,
                () -> service.create(
                        "CN", "Chi nhánh", OrgUnitType.BRANCH, legal.requireId(), null, "Hải Phòng", "0225 2"));
        assertThat(branch.getAddress()).isEqualTo("Hải Phòng");
        assertThat(branch.getPhone()).isEqualTo("0225 2");
        // Hóa đơn của chi nhánh mang mã số thuế và địa chỉ của pháp nhân.
        assertThat(as(tenant, () -> masterData.legalEntityOf(branch.requireId())))
                .contains(new LegalEntityInfo(legal.requireId(), "Công ty", "0101234567", "Hà Nội", "024 1"));
        assertThat(as(tenant, () -> masterData.onlyLegalEntity())).isPresent();

        assertCode(
                () -> as(
                        tenant,
                        () -> service.create(
                                "PB", "Phòng", OrgUnitType.DEPARTMENT, legal.requireId(), null, "Hà Nội", null)),
                CommonErrorCode.VALIDATION);
        OrgUnit department = create(tenant, "PB", OrgUnitType.DEPARTMENT, legal.requireId(), null);
        assertCode(
                () -> as(
                        tenant,
                        () -> service.update(
                                department.requireId(),
                                0,
                                "Phòng",
                                legal.requireId(),
                                null,
                                null,
                                "024 3",
                                MasterStatus.ACTIVE)),
                CommonErrorCode.VALIDATION);

        create(tenant, "PN2", OrgUnitType.LEGAL_ENTITY, null, null);
        assertThat(as(tenant, () -> masterData.onlyLegalEntity())).isEmpty();
    }

    @Test
    void codeIsUniquePerTenantAndFreeInAnotherTenant() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        create(a, "TRUNG", OrgUnitType.LEGAL_ENTITY, null, null);

        assertCode(() -> create(a, "TRUNG", OrgUnitType.LEGAL_ENTITY, null, null), MasterDataErrorCode.CODE_TAKEN);
        assertThat(create(b, "TRUNG", OrgUnitType.LEGAL_ENTITY, null, null).getCode())
                .isEqualTo("TRUNG");
    }

    @Test
    void movingAUnitUnderItsOwnDescendantIsRefusedAndAnotherParentIsAllowed() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit legal = create(tenant, "PN", OrgUnitType.LEGAL_ENTITY, null, null);
        OrgUnit dept = create(tenant, "PB1", OrgUnitType.DEPARTMENT, legal.requireId(), null);
        OrgUnit sub = create(tenant, "PB2", OrgUnitType.DEPARTMENT, dept.requireId(), null);
        OrgUnit other = create(tenant, "PB3", OrgUnitType.DEPARTMENT, legal.requireId(), null);

        assertCode(() -> move(tenant, dept, sub.requireId()), MasterDataErrorCode.HIERARCHY_CYCLE);
        assertCode(() -> move(tenant, dept, dept.requireId()), MasterDataErrorCode.HIERARCHY_CYCLE);

        OrgUnit moved = move(tenant, sub, other.requireId());
        assertThat(moved.getParentId()).isEqualTo(other.requireId());
    }

    @Test
    void aUnitWithActiveChildrenCannotBeDeactivatedAndAnInactiveParentRefusesNewChildren() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit legal = create(tenant, "PN", OrgUnitType.LEGAL_ENTITY, null, null);
        OrgUnit dept = create(tenant, "PB", OrgUnitType.DEPARTMENT, legal.requireId(), null);
        OrgUnit child = create(tenant, "PB-CON", OrgUnitType.DEPARTMENT, dept.requireId(), null);

        assertCode(() -> setStatus(tenant, dept, MasterStatus.INACTIVE), MasterDataErrorCode.HAS_ACTIVE_CHILDREN);

        OrgUnit childOff = setStatus(tenant, child, MasterStatus.INACTIVE);
        OrgUnit deptOff = setStatus(tenant, dept, MasterStatus.INACTIVE);
        assertThat(childOff.getStatus()).isEqualTo(MasterStatus.INACTIVE);
        assertThat(as(tenant, () -> directory.existsActive(dept.requireId()))).isFalse();
        assertThat(as(tenant, () -> directory.existsActive(legal.requireId()))).isTrue();
        assertCode(
                () -> create(tenant, "PB-MOI", OrgUnitType.DEPARTMENT, dept.requireId(), null),
                MasterDataErrorCode.REFERENCE_INACTIVE);
        assertCode(() -> setStatus(tenant, childOff, MasterStatus.ACTIVE), MasterDataErrorCode.REFERENCE_INACTIVE);
        assertThat(setStatus(tenant, deptOff, MasterStatus.ACTIVE).getStatus()).isEqualTo(MasterStatus.ACTIVE);
    }

    @Test
    void anotherTenantNeitherSeesNorWritesTheUnitAndDeleteIsNotGranted() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        OrgUnit mine = create(a, "RIENG", OrgUnitType.LEGAL_ENTITY, null, null);
        String insertForA =
                "insert into md.org_unit (id, tenant_id, code, name, unit_type, status, version, created_at,"
                        + " created_by, updated_at, updated_by) values (gen_random_uuid(), '" + a
                        + "', 'GIAMAO', 'Giả mạo', 'LEGAL_ENTITY', 'ACTIVE', 0, now(), gen_random_uuid(), now(), gen_random_uuid())";

        assertCode(() -> as(b, () -> service.get(mine.requireId())), CommonErrorCode.NOT_FOUND);
        assertThat(as(b, () -> service.page(null, null, PageRequest.of(0, 50)).getTotalElements()))
                .isZero();
        assertThat(as(b, () -> directory.existsActive(mine.requireId()))).isFalse();
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, b, insertForA)).isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, a, "delete from md.org_unit where id = '" + mine.requireId() + "'"))
                .as("dữ liệu chủ không xóa cứng: mep_app không có quyền delete")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        a,
                        "update md.org_unit set parent_id = id where id = '" + mine.requireId() + "'"))
                .as("không tự làm cha của chính mình")
                .isEqualTo("23514");
    }

    @Test
    void codeUniquenessIgnoresCase() {
        UUID tenant = TenantFixtures.newTenant();
        create(tenant, "Pn-Hoa", OrgUnitType.LEGAL_ENTITY, null, null);

        assertCode(
                () -> create(tenant, "PN-HOA", OrgUnitType.LEGAL_ENTITY, null, null), MasterDataErrorCode.CODE_TAKEN);
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        "insert into md.org_unit (id, tenant_id, code, name, unit_type, status, version, created_at,"
                                + " created_by, updated_at, updated_by) values (gen_random_uuid(), '" + tenant
                                + "', 'pn-hoa', 'X', 'LEGAL_ENTITY', 'ACTIVE', 0, now(), gen_random_uuid(), now(),"
                                + " gen_random_uuid())"))
                .as("chỉ mục duy nhất theo lower(code) chặn cả khi service bị vượt qua")
                .isEqualTo("23505");
    }

    @Test
    void permissionsAreCheckedAtTheService() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit legal = create(tenant, "PN", OrgUnitType.LEGAL_ENTITY, null, null);

        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> service.create("X", "X", OrgUnitType.LEGAL_ENTITY, null, null, null, null),
                        "masterdata.org-unit:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(tenant, () -> service.get(legal.requireId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> service.update(legal.requireId(), 0, "Tên", null, null, null, null, MasterStatus.ACTIVE),
                        "masterdata.org-unit:read",
                        "masterdata.org-unit:create"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void staleVersionIsRefusedWithConflict() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit legal = create(tenant, "PN", OrgUnitType.LEGAL_ENTITY, null, null);
        long version = legal.getVersion();

        as(
                tenant,
                () -> service.update(
                        legal.requireId(), version, "Tên mới", null, null, null, null, MasterStatus.ACTIVE));

        assertCode(
                () -> as(
                        tenant,
                        () -> service.update(
                                legal.requireId(), version, "Tên khác", null, null, null, null, MasterStatus.ACTIVE)),
                CommonErrorCode.CONFLICT);
    }

    @Test
    void concurrentCreatesOfTheSameCodeLeaveOneAndTheOthersSeeCodeTaken() {
        UUID tenant = TenantFixtures.newTenant();

        var outcomes = Concurrency.runTogether(
                4,
                Duration.ofSeconds(30),
                () -> create(tenant, "DONG-THOI", OrgUnitType.LEGAL_ENTITY, null, null)
                        .requireId());

        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(o -> !o.isSuccess())
                .allSatisfy(o -> assertThat(o.error())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.errorCode()).isEqualTo(MasterDataErrorCode.CODE_TAKEN)));
    }

    @Test
    void twoMovesThatTogetherWouldCloseACycleLeaveExactlyOneStanding() {
        UUID tenant = TenantFixtures.newTenant();
        OrgUnit legal = create(tenant, "PN", OrgUnitType.LEGAL_ENTITY, null, null);
        OrgUnit one = create(tenant, "PB1", OrgUnitType.DEPARTMENT, legal.requireId(), null);
        OrgUnit two = create(tenant, "PB2", OrgUnitType.DEPARTMENT, legal.requireId(), null);
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            boolean first = next.getAndIncrement() == 0;
            return first ? move(tenant, one, two.requireId()) : move(tenant, two, one.requireId());
        });

        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(o -> !o.isSuccess())
                .allSatisfy(o -> assertThat(o.error())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.errorCode()).isEqualTo(MasterDataErrorCode.HIERARCHY_CYCLE)));
    }

    // ---------------------------------------------------------------- công cụ

    private OrgUnit create(UUID tenant, String code, OrgUnitType type, UUID parent, String taxCode) {
        return as(tenant, () -> service.create(code, "Tên " + code, type, parent, taxCode, null, null));
    }

    private OrgUnit move(UUID tenant, OrgUnit unit, UUID newParent) {
        return as(tenant, () -> {
            OrgUnit current = service.get(unit.requireId());
            return service.update(
                    current.requireId(),
                    current.getVersion(),
                    current.getName(),
                    newParent,
                    current.getTaxCode(),
                    current.getAddress(),
                    current.getPhone(),
                    current.getStatus());
        });
    }

    private OrgUnit setStatus(UUID tenant, OrgUnit unit, MasterStatus status) {
        return as(tenant, () -> {
            OrgUnit current = service.get(unit.requireId());
            return service.update(
                    current.requireId(),
                    current.getVersion(),
                    current.getName(),
                    current.getParentId(),
                    current.getTaxCode(),
                    current.getAddress(),
                    current.getPhone(),
                    status);
        });
    }

    private static <T> T as(UUID tenant, java.util.function.Supplier<T> action) {
        return AsTenantUser.call(tenant, action, ALL);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
