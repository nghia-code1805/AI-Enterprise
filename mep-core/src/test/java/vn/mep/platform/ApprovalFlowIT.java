package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import vn.mep.platform.internal.approval.ApprovalErrorCode;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.iam.AccessErrorCode;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherService;
import vn.mep.testsupport.web.ApiRequests;

/**
 * Luồng duyệt cấu hình được (mục 10.4, ADR 0022) trên PostgreSQL thật: chọn luồng theo khoảng giá trị và độ ưu tiên, duyệt
 * nhiều cấp theo vai trò (kể cả phạm vi đơn vị), quản lý luồng qua service và API ({@code ETag} theo cả thay đổi chỉ ở cấp,
 * quyền, cách ly tenant) và chặn xóa vai trò đang được luồng dùng. Mỗi test dùng tenant riêng.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class ApprovalFlowIT {

    private static final String DOC_TYPE = SampleVoucher.DOCUMENT_TYPE;
    private static final UUID ORG_UNIT = SampleVoucherService.ORG_UNIT;
    private static final String[] ACCESS_ADMIN = {
        "platform.role:read",
        "platform.role:create",
        "platform.role:update",
        "platform.role:cancel",
        "platform.user:read",
        "platform.user:create",
        "platform.user-role:read",
        "platform.user-role:create"
    };
    private static final String[] FLOW_ADMIN = {
        "platform.approval-flow:read", "platform.approval-flow:create", "platform.approval-flow:update"
    };

    @Autowired
    ApprovalFlowService flows;

    @Autowired
    AccessService access;

    @Autowired
    TenantSettingService settings;

    @Autowired
    SampleVoucherService vouchers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    // ---- duyệt nhiều cấp ----

    @Test
    void twoLevelFlowNeedsTwoDifferentApproversInOrder() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        UUID first = userWithRole(tenant, roleOne, null);
        UUID second = userWithRole(tenant, roleTwo, null);
        createFlow(tenant, "Hai cấp", "10000", null, 1, roleOne, roleTwo);
        UUID id = pendingVoucher(tenant, "50000");

        assertThat(as(tenant, first, () -> vouchers.approve(id))).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
        assertThat(docNoOf(tenant, id)).isNull();

        assertThat(as(tenant, second, () -> vouchers.approve(id))).isEqualTo(DocumentStatus.APPROVED);
        assertThat(docNoOf(tenant, id)).isNotNull();
    }

    @Test
    void approverOfAnotherLevelIsNotEligible() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        UUID holderOfTwo = userWithRole(tenant, roleTwo, null);
        createFlow(tenant, "Hai cấp", "10000", null, 1, roleOne, roleTwo);
        UUID id = pendingVoucher(tenant, "50000");

        BusinessException refused =
                thrown(() -> as(tenant, holderOfTwo, () -> vouchers.approve(id)), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVER_NOT_ELIGIBLE);
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void samePersonCannotApproveTwoLevels() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        UUID both = userWithRole(tenant, roleOne, null);
        assign(tenant, both, roleTwo, null);
        createFlow(tenant, "Hai cấp", "10000", null, 1, roleOne, roleTwo);
        UUID id = pendingVoucher(tenant, "50000");
        as(tenant, both, () -> vouchers.approve(id));

        BusinessException refused = thrown(() -> as(tenant, both, () -> vouchers.approve(id)), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void twoHoldersOfTheFirstRoleCannotBothApproveTheFirstLevel() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        UUID x = userWithRole(tenant, roleOne, null);
        UUID y = userWithRole(tenant, roleOne, null);
        createFlow(tenant, "Hai cấp", "10000", null, 1, roleOne, roleTwo);
        UUID id = pendingVoucher(tenant, "50000");
        UUID[] approvers = {x, y};
        AtomicInteger next = new AtomicInteger();

        // Duyệt cấp 1 không sửa cột nào của chứng từ: chỉ khóa dòng mới buộc lần sau thấy lần trước.
        var outcomes = Concurrency.runTogether(2, java.time.Duration.ofSeconds(30), () -> {
            UUID approver = approvers[next.getAndIncrement()];
            return as(tenant, approver, () -> vouchers.approve(id));
        });

        assertThat(outcomes.stream().filter(Concurrency.Outcome::isSuccess)).hasSize(1);
        Throwable failure = outcomes.stream()
                .map(Concurrency.Outcome::error)
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .orElseThrow();
        assertThat(failure).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) failure).errorCode())
                .isIn(DocumentErrorCode.APPROVER_NOT_ELIGIBLE, CommonErrorCode.CONFLICT);
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
        long approvals = TenantContext.callAs(
                tenant,
                TenantContext.SYSTEM_USER_ID,
                () -> txTemplate()
                        .execute(s -> jdbc.sql("select count(*) from plt.document_event where document_id = :id"
                                        + " and action = 'APPROVE'")
                                .param("id", id)
                                .query(Long.class)
                                .single()));
        assertThat(approvals).isEqualTo(1);
    }

    @Test
    void directorExceptionNeverLetsOnePersonApproveTwoLevels() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        UUID director = userWithRole(tenant, roleOne, null);
        assign(tenant, director, roleTwo, null);
        as(
                tenant,
                UUID.randomUUID(),
                () -> settings.update(TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED, "true", null),
                "platform.tenant-setting:update");
        createFlow(tenant, "Hai cấp", "10000", null, 1, roleOne, roleTwo);
        UUID id = pendingVoucher(tenant, "50000");
        as(tenant, director, () -> vouchers.approve(id));

        BusinessException refused = thrown(
                () -> as(
                        tenant,
                        director,
                        () -> vouchers.approve(id, "Giám đốc kiêm cả hai cấp duyệt nên tự duyệt luôn"),
                        "platform.separation-exception:approve"),
                BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void shorteningTheFlowMidwayStillNeedsTheRoleOfTheLastLevel() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        UUID roleThree = role(tenant);
        UUID first = userWithRole(tenant, roleOne, null);
        UUID second = userWithRole(tenant, roleTwo, null);
        UUID holderOfOne = userWithRole(tenant, roleOne, null);
        UUID nobody = UUID.randomUUID();
        var flow = createFlow(tenant, "Ba cấp", null, null, 1, roleOne, roleTwo, roleThree);
        UUID id = pendingVoucher(tenant, "5000");
        as(tenant, first, () -> vouchers.approve(id));
        as(tenant, second, () -> vouchers.approve(id));
        // Rút luồng còn một cấp khi chứng từ đang chờ cấp 3: người không giữ vai trò nào không được chốt.
        asFlowAdmin(
                tenant,
                () -> flows.update(flow.flow().requireId(), 0, "Ba cấp", null, null, 1, true, List.of(roleOne)));

        BusinessException refused =
                thrown(() -> as(tenant, nobody, () -> vouchers.approve(id)), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVER_NOT_ELIGIBLE);
        assertThat(as(tenant, holderOfOne, () -> vouchers.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void levelsOfAFlowAreInvisibleToOtherTenants() {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();
        UUID roleOne = role(tenantA);
        UUID flowId =
                createFlow(tenantA, "Của A", null, null, 1, roleOne).flow().requireId();

        long seenByB = TenantContext.callAs(
                tenantB,
                TenantContext.SYSTEM_USER_ID,
                () -> txTemplate()
                        .execute(s -> jdbc.sql("select count(*) from plt.approval_flow_level where flow_id = :id")
                                .param("id", flowId)
                                .query(Long.class)
                                .single()));
        long seenByA = TenantContext.callAs(
                tenantA,
                TenantContext.SYSTEM_USER_ID,
                () -> txTemplate()
                        .execute(s -> jdbc.sql("select count(*) from plt.approval_flow_level where flow_id = :id")
                                .param("id", flowId)
                                .query(Long.class)
                                .single()));

        assertThat(seenByB).isZero();
        assertThat(seenByA).isEqualTo(1);
    }

    @Test
    void voucherBelowTheRangeFallsBackToASingleStepWithoutRoleCheck() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        createFlow(tenant, "Từ 10 nghìn", "10000", null, 1, roleOne);
        UUID id = pendingVoucher(tenant, "5000");

        assertThat(as(tenant, UUID.randomUUID(), () -> vouchers.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void upperBoundOfTheRangeIsExclusive() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        createFlow(tenant, "Dưới 10 nghìn", null, "10000", 1, roleOne);
        UUID atBound = pendingVoucher(tenant, "10000");

        // [min, max): 10000 không thuộc luồng, nên rơi về một cấp mặc định.
        assertThat(as(tenant, UUID.randomUUID(), () -> vouchers.approve(atBound)))
                .isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void higherPriorityFlowWinsWhenRangesOverlap() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleLow = role(tenant);
        UUID roleHigh = role(tenant);
        UUID holderOfLow = userWithRole(tenant, roleLow, null);
        UUID holderOfHigh = userWithRole(tenant, roleHigh, null);
        createFlow(tenant, "Mặc định", null, null, 1, roleLow);
        createFlow(tenant, "Ưu tiên", "1000", null, 5, roleHigh);
        UUID id = pendingVoucher(tenant, "5000");

        BusinessException refused =
                thrown(() -> as(tenant, holderOfLow, () -> vouchers.approve(id)), BusinessException.class);
        DocumentStatus status = as(tenant, holderOfHigh, () -> vouchers.approve(id));

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVER_NOT_ELIGIBLE);
        assertThat(status).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void exceptionVoucherFollowsTheFlowOfItsOwnFlowType() {
        UUID tenant = TenantFixtures.newTenant();
        UUID normalRole = role(tenant);
        UUID managerRole = role(tenant);
        UUID directorRole = role(tenant);
        UUID normalApprover = userWithRole(tenant, normalRole, null);
        UUID manager = userWithRole(tenant, managerRole, null);
        UUID director = userWithRole(tenant, directorRole, null);
        createFlow(tenant, "Thường", null, null, 1, normalRole);
        asFlowAdmin(
                tenant,
                () -> flows.create(
                        SampleVoucher.EXCEPTION_FLOW_TYPE,
                        "Ngoại lệ",
                        null,
                        null,
                        1,
                        true,
                        List.of(managerRole, directorRole)));
        UUID normal = pendingVoucher(tenant, "5000", "SV");
        UUID exception = pendingVoucher(tenant, "5000", SampleVoucher.EXCEPTION_CODE_PREFIX);

        BusinessException normalApproverRefused =
                thrown(() -> as(tenant, normalApprover, () -> vouchers.approve(exception)), BusinessException.class);
        assertThat(normalApproverRefused.errorCode()).isEqualTo(DocumentErrorCode.APPROVER_NOT_ELIGIBLE);
        assertThat(as(tenant, manager, () -> vouchers.approve(exception))).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(as(tenant, director, () -> vouchers.approve(exception))).isEqualTo(DocumentStatus.APPROVED);
        // Số chứng từ vẫn theo loại chứng từ, không theo loại luồng.
        assertThat(docNoOf(tenant, exception)).startsWith("SV-");
        assertThat(as(tenant, normalApprover, () -> vouchers.approve(normal))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void exceptionVoucherCannotBeSubmittedWithoutAConfiguredFlow() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        SampleVoucher voucher = as(
                tenant,
                creator,
                () -> vouchers.create(ORG_UNIT, LocalDate.of(2026, 3, 15), "EXC-NOFLOW", new BigDecimal("5000")));

        BusinessException refused =
                thrown(() -> as(tenant, creator, () -> vouchers.submit(voucher.requireId())), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVAL_FLOW_MISSING);
        assertThat(statusOf(tenant, voucher.requireId())).isEqualTo("DRAFT");
    }

    @Test
    void deactivatingTheExceptionFlowAfterSubmitBlocksTheApproval() {
        UUID tenant = TenantFixtures.newTenant();
        UUID managerRole = role(tenant);
        UUID manager = userWithRole(tenant, managerRole, null);
        ApprovalFlowService.FlowDetail flow = asFlowAdmin(
                tenant,
                () -> flows.create(
                        SampleVoucher.EXCEPTION_FLOW_TYPE, "Ngoại lệ", null, null, 1, true, List.of(managerRole)));
        UUID exception = pendingVoucher(tenant, "5000", SampleVoucher.EXCEPTION_CODE_PREFIX);
        asFlowAdmin(
                tenant,
                () -> flows.update(flow.flow().requireId(), 0, "Ngoại lệ", null, null, 1, false, List.of(managerRole)));

        BusinessException refused =
                thrown(() -> as(tenant, manager, () -> vouchers.approve(exception)), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVAL_FLOW_MISSING);
        assertThat(statusOf(tenant, exception)).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void inactiveFlowIsIgnored() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        createFlow(tenant, "Đã tắt", null, null, 1, false, roleOne);
        UUID id = pendingVoucher(tenant, "5000");

        assertThat(as(tenant, UUID.randomUUID(), () -> vouchers.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void roleScopedToAnotherOrgUnitDoesNotQualify() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID otherUnitOnly = userWithRole(tenant, roleOne, UUID.randomUUID());
        UUID sameUnit = userWithRole(tenant, roleOne, ORG_UNIT);
        createFlow(tenant, "Một cấp", null, null, 1, roleOne);
        UUID id = pendingVoucher(tenant, "5000");

        BusinessException refused =
                thrown(() -> as(tenant, otherUnitOnly, () -> vouchers.approve(id)), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVER_NOT_ELIGIBLE);
        assertThat(as(tenant, sameUnit, () -> vouchers.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    /** Vai trò giao ở đơn vị cấp trên có hiệu lực ở cấp dưới; giao ở cấp dưới thì không lên cấp trên (ADR 0074, TK-214). */
    @Test
    void roleAtAParentUnitQualifiesForTheUnitsBelowButNotTheOtherWayRound() {
        UUID tenant = TenantFixtures.newTenant();
        UUID company = UUID.randomUUID();
        UUID branch = TenantFixtures.newBranch(tenant, company);
        UUID shop = TenantFixtures.newBranch(tenant, branch);
        UUID roleOne = role(tenant);
        UUID above = userWithRole(tenant, roleOne, company);
        UUID below = userWithRole(tenant, roleOne, shop);
        createFlow(tenant, "Một cấp", null, null, 1, roleOne);
        UUID id = as(tenant, UUID.randomUUID(), () -> {
            UUID created = vouchers.create(branch, LocalDate.of(2026, 3, 15), "SV-TREN", new BigDecimal("5000"))
                    .requireId();
            vouchers.submit(created);
            return created;
        });

        BusinessException refused =
                thrown(() -> as(tenant, below, () -> vouchers.approve(id)), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVER_NOT_ELIGIBLE);
        assertThat(as(tenant, above, () -> vouchers.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void disabledUserCannotApproveEvenWithTheRole() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID user = userWithRole(tenant, roleOne, null);
        createFlow(tenant, "Một cấp", null, null, 1, roleOne);
        UUID id = pendingVoucher(tenant, "5000");
        TenantContext.runAs(
                tenant,
                TenantContext.SYSTEM_USER_ID,
                () -> new org.springframework.transaction.support.TransactionTemplate(txManager())
                        .executeWithoutResult(
                                s -> jdbc.sql("update plt.app_user set status = 'DISABLED' where id = :id")
                                        .param("id", user)
                                        .update()));

        BusinessException refused = thrown(() -> as(tenant, user, () -> vouchers.approve(id)), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.APPROVER_NOT_ELIGIBLE);
    }

    // ---- quản lý luồng qua service ----

    @Test
    void flowIsCreatedAndReadBackWithOrderedLevels() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);

        var created = createFlow(tenant, "Hai cấp", "1000", "90000", 3, roleTwo, roleOne);
        var read = asFlowAdmin(tenant, () -> flows.get(created.flow().requireId()));

        assertThat(read.roleIds()).containsExactly(roleTwo, roleOne);
        assertThat(read.flow().getMinAmount()).isEqualByComparingTo("1000");
        assertThat(read.flow().getMaxAmount()).isEqualByComparingTo("90000");
        assertThat(read.flow().getVersion()).isZero();
    }

    @Test
    void duplicateNameUnknownRoleAndBadInputAreRejected() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        createFlow(tenant, "Trùng tên", null, null, 1, roleOne);

        BusinessException duplicate =
                thrown(() -> createFlow(tenant, "Trùng tên", null, null, 1, roleOne), BusinessException.class);
        BusinessException unknownRole = thrown(
                () -> createFlow(tenant, "Vai trò lạ", null, null, 1, UUID.randomUUID()), BusinessException.class);
        BusinessException inverted =
                thrown(() -> createFlow(tenant, "Khoảng ngược", "9000", "1000", 1, roleOne), BusinessException.class);
        BusinessException noLevels =
                thrown(() -> createFlow(tenant, "Không cấp", null, null, 1), BusinessException.class);

        assertThat(duplicate.errorCode()).isEqualTo(ApprovalErrorCode.FLOW_NAME_TAKEN);
        assertThat(unknownRole.errorCode()).isEqualTo(ApprovalErrorCode.FLOW_ROLE_UNKNOWN);
        assertThat(inverted.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
        assertThat(noLevels.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
    }

    @Test
    void roleOfAnotherTenantIsUnknown() {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();
        UUID roleOfB = role(tenantB);

        BusinessException refused = thrown(
                () -> createFlow(tenantA, "Vai trò tenant khác", null, null, 1, roleOfB), BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(ApprovalErrorCode.FLOW_ROLE_UNKNOWN);
    }

    @Test
    void changingOnlyTheLevelsBumpsTheVersion() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        var created = createFlow(tenant, "Đổi cấp", null, null, 1, roleOne);
        UUID id = created.flow().requireId();

        var updated = asFlowAdmin(
                tenant, () -> flows.update(id, 0, "Đổi cấp", null, null, 1, true, List.of(roleOne, roleTwo)));

        assertThat(updated.flow().getVersion()).isEqualTo(1);
        assertThat(updated.roleIds()).containsExactly(roleOne, roleTwo);
        BusinessException stale = thrown(
                () -> asFlowAdmin(tenant, () -> flows.update(id, 0, "Đổi cấp", null, null, 1, true, List.of(roleOne))),
                BusinessException.class);
        assertThat(stale.errorCode()).isEqualTo(CommonErrorCode.CONFLICT);
        assertThat(asFlowAdmin(tenant, () -> flows.get(id)).roleIds()).containsExactly(roleOne, roleTwo);
    }

    @Test
    void renamingToAnExistingNameIsRejectedButKeepingTheOwnNameIsFine() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        createFlow(tenant, "Luồng A", null, null, 1, roleOne);
        var second = createFlow(tenant, "Luồng B", null, null, 1, roleOne);
        UUID id = second.flow().requireId();

        BusinessException taken = thrown(
                () -> asFlowAdmin(tenant, () -> flows.update(id, 0, "Luồng A", null, null, 1, true, List.of(roleOne))),
                BusinessException.class);
        var same = asFlowAdmin(tenant, () -> flows.update(id, 0, "Luồng B", null, null, 2, true, List.of(roleOne)));

        assertThat(taken.errorCode()).isEqualTo(ApprovalErrorCode.FLOW_NAME_TAKEN);
        assertThat(same.flow().getPriority()).isEqualTo(2);
    }

    @Test
    void flowsAreInvisibleToOtherTenantsAndNeedPermissions() {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();
        UUID roleOne = role(tenantA);
        var created = createFlow(tenantA, "Của A", null, null, 1, roleOne);

        var seenByB = asFlowAdmin(tenantB, () -> flows.page(DOC_TYPE, PageRequest.of(0, 20)));
        BusinessException notFound = thrown(
                () -> asFlowAdmin(tenantB, () -> flows.get(created.flow().requireId())), BusinessException.class);
        Throwable denied = catchThrowable(() ->
                as(tenantA, UUID.randomUUID(), () -> flows.page(DOC_TYPE, PageRequest.of(0, 20)), "sales.order:read"));

        assertThat(seenByB.getTotalElements()).isZero();
        assertThat(notFound.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND);
        assertThat(denied).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void roleUsedByAFlowCannotBeDeleted() {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        createFlow(tenant, "Dùng vai trò", null, null, 1, roleOne);

        BusinessException refused = thrown(
                () -> as(
                        tenant,
                        UUID.randomUUID(),
                        () -> {
                            access.deleteRole(roleOne, 0);
                            return null;
                        },
                        ACCESS_ADMIN),
                BusinessException.class);

        assertThat(refused.errorCode()).isEqualTo(AccessErrorCode.ROLE_IN_USE);
    }

    // ---- API ----

    @Test
    void apiCreatesReadsAndUpdatesWithETag() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        UUID roleTwo = role(tenant);
        var admin = TestPrincipals.newUser(tenant, FLOW_ADMIN);
        String body = """
                {"docType":"%s","name":"Qua API","minAmount":"1000","maxAmount":null,"priority":2,"active":true,
                 "roleIds":["%s"]}""".formatted(DOC_TYPE, roleOne);

        String location = mvc.perform(
                        ApiRequests.postJson("/api/approval-flows", body).with(authentication(admin)))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.minAmount").value("1000"))
                .andExpect(jsonPath("$.roleIds", hasSize(1)))
                .andReturn()
                .getResponse()
                .getHeader("Location");
        assertThat(location).startsWith("/api/approval-flows/");

        mvc.perform(get(location).with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""));
        mvc.perform(get("/api/approval-flows?docType=" + DOC_TYPE).with(authentication(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].levelCount").value(1));

        String update = """
                {"name":"Qua API","minAmount":"1000","maxAmount":null,"priority":2,"active":true,
                 "roleIds":["%s","%s"]}""".formatted(roleOne, roleTwo);
        mvc.perform(put(location)
                        .with(authentication(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("MEP-API-PRECONDITION-REQUIRED"));
        mvc.perform(put(location)
                        .with(authentication(admin))
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""));
        mvc.perform(put(location)
                        .with(authentication(admin))
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
    }

    @Test
    void apiRejectsAUserWithoutThePermissionAndUnknownFields() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID roleOne = role(tenant);
        var reader = TestPrincipals.newUser(tenant, "platform.approval-flow:read");
        var admin = TestPrincipals.newUser(tenant, FLOW_ADMIN);
        String body = """
                {"docType":"%s","name":"Không quyền","priority":1,"active":true,"roleIds":["%s"]}""".formatted(DOC_TYPE, roleOne);

        mvc.perform(ApiRequests.postJson("/api/approval-flows", body).with(authentication(reader)))
                .andExpect(status().isForbidden());
        mvc.perform(ApiRequests.postJson(
                                "/api/approval-flows", body.replace("\"priority\"", "\"tenantId\":\"x\",\"priority\""))
                        .with(authentication(admin)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
        mvc.perform(ApiRequests.postJson(
                                "/api/approval-flows",
                                body.replace("\"roleIds\":[\"" + roleOne + "\"]", "\"roleIds\":[]"))
                        .with(authentication(admin)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
    }

    @Test
    void typesTellWhichHaveAnAmountAndWhichNeedAFlow() throws Exception {
        UUID tenant = TenantFixtures.newTenant();

        mvc.perform(get("/api/approval-flows/types")
                        .with(authentication(TestPrincipals.newUser(tenant, "platform.approval-flow:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.type == 'SALES_ORDER')].hasAmount").value(true))
                .andExpect(jsonPath("$[?(@.type == 'SALES_ORDER')].required").value(false))
                .andExpect(jsonPath("$[?(@.type == 'SALES_ORDER_EXCEPTION')].required")
                        .value(true))
                .andExpect(jsonPath("$[?(@.type == 'SALES_ORDER_EXCEPTION')].approvePermission")
                        .value("sales.order:approve"))
                .andExpect(jsonPath("$[?(@.type == 'STOCK_RECEIPT')].hasAmount").value(true))
                .andExpect(
                        jsonPath("$[?(@.type == 'STOCK_TRANSFER')].hasAmount").value(false))
                .andExpect(jsonPath("$[?(@.type == 'STOCK_ISSUE_OVER_NORM')].hasAmount")
                        .value(false))
                .andExpect(
                        jsonPath("$[?(@.type == 'PRODUCTION_ORDER')].hasAmount").value(false))
                .andExpect(jsonPath("$[?(@.type == 'STOCK_COUNT')].required").value(true))
                .andExpect(jsonPath("$[?(@.type == 'PAYROLL')].required").value(true));
    }

    @Test
    void aFlowOfAnUnknownTypeOrAThresholdOnATypeWithoutAmountIsRefused() {
        UUID tenant = TenantFixtures.newTenant();
        UUID role = role(tenant);

        BusinessException unknown = thrown(
                () -> asFlowAdmin(
                        tenant, () -> flows.create("SALES_ODER", "Gõ sai", null, null, 0, true, List.of(role))),
                BusinessException.class);
        BusinessException threshold = thrown(
                () -> asFlowAdmin(
                        tenant,
                        () -> flows.create(
                                "STOCK_TRANSFER", "Ngưỡng", null, new BigDecimal("5"), 0, true, List.of(role))),
                BusinessException.class);

        assertThat(unknown.violations()).extracting(v -> v.field()).containsExactly("docType");
        assertThat(threshold.violations()).extracting(v -> v.field()).containsExactly("maxAmount");
    }

    @Test
    void theWarningsMatchWhatHappensToADocument() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID role = role(tenant);
        createFlow(tenant, "Từ 10.000", "10000", null, 0, role);
        var viewer = TestPrincipals.newUser(tenant, "platform.approval-flow:read");

        mvc.perform(get("/api/approval-flows/coverage").with(authentication(viewer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.docType == '" + DOC_TYPE + "')].warnings[0].problem")
                        .value("AMOUNT_GAP"))
                .andExpect(jsonPath("$[?(@.docType == '" + DOC_TYPE + "')].warnings[0].from")
                        .value("0"))
                .andExpect(jsonPath("$[?(@.docType == '" + DOC_TYPE + "')].warnings[0].to")
                        .value("10000"))
                .andExpect(jsonPath("$[?(@.docType == '" + DOC_TYPE + "')].warnings[1].problem")
                        .value("ROLE_CANNOT_APPROVE"))
                .andExpect(jsonPath("$[?(@.docType == 'STOCK_COUNT')].warnings[0].problem")
                        .value("FLOW_REQUIRED"));

        // Đúng như cảnh báo: chứng từ rơi vào khoảng hở được một người không giữ vai trò nào duyệt.
        UUID small = pendingVoucher(tenant, "9999");
        as(tenant, UUID.randomUUID(), () -> vouchers.approve(small));
        assertThat(statusOf(tenant, small)).isEqualTo("APPROVED");
    }

    // ---- trợ giúp ----

    private UUID role(UUID tenant) {
        return as(
                        tenant,
                        UUID.randomUUID(),
                        () -> access.createRole("VT-" + UUID.randomUUID(), null, Set.of()),
                        ACCESS_ADMIN)
                .role()
                .requireId();
    }

    private UUID userWithRole(UUID tenant, UUID roleId, UUID orgUnitId) {
        UUID user = UUID.randomUUID();
        as(tenant, UUID.randomUUID(), () -> access.registerUser(user, "Người dùng " + user), ACCESS_ADMIN);
        assign(tenant, user, roleId, orgUnitId);
        return user;
    }

    private void assign(UUID tenant, UUID user, UUID roleId, UUID orgUnitId) {
        if (orgUnitId != null) {
            TenantFixtures.ensureOrgUnit(tenant, orgUnitId);
        }
        as(tenant, UUID.randomUUID(), () -> access.assignRole(user, roleId, orgUnitId, null), ACCESS_ADMIN);
    }

    private ApprovalFlowService.FlowDetail createFlow(
            UUID tenant, String name, String min, String max, int priority, UUID... roles) {
        return createFlow(tenant, name, min, max, priority, true, roles);
    }

    private ApprovalFlowService.FlowDetail createFlow(
            UUID tenant, String name, String min, String max, int priority, boolean active, UUID... roles) {
        return asFlowAdmin(
                tenant,
                () -> flows.create(
                        DOC_TYPE,
                        name,
                        min == null ? null : new BigDecimal(min),
                        max == null ? null : new BigDecimal(max),
                        priority,
                        active,
                        List.of(roles)));
    }

    private UUID pendingVoucher(UUID tenant, String amount) {
        return pendingVoucher(tenant, amount, "SV");
    }

    private UUID pendingVoucher(UUID tenant, String amount, String codePrefix) {
        UUID creator = UUID.randomUUID();
        SampleVoucher voucher = as(
                tenant,
                creator,
                () -> vouchers.create(
                        ORG_UNIT,
                        LocalDate.of(2026, 3, 15),
                        codePrefix + UUID.randomUUID().toString().substring(0, 8),
                        new BigDecimal(amount)));
        as(tenant, creator, () -> vouchers.submit(voucher.requireId()));
        return voucher.requireId();
    }

    private String statusOf(UUID tenant, UUID id) {
        return query(tenant, "select status from tst.sample_voucher where id = :id", id);
    }

    private String docNoOf(UUID tenant, UUID id) {
        return query(tenant, "select doc_no from tst.sample_voucher where id = :id", id);
    }

    /** Giá trị cột đầu của dòng duy nhất; cột có thể rỗng nên đọc qua danh sách (cột rỗng ra {@code null}). */
    private String query(UUID tenant, String sql, UUID id) {
        return TenantContext.callAs(
                tenant,
                TenantContext.SYSTEM_USER_ID,
                () -> new org.springframework.transaction.support.TransactionTemplate(txManager())
                        .execute(s -> jdbc.sql(sql)
                                .param("id", id)
                                .query((rs, n) -> java.util.Optional.ofNullable(rs.getString(1)))
                                .single()
                                .orElse(null)));
    }

    @Autowired
    org.springframework.transaction.PlatformTransactionManager transactionManager;

    private org.springframework.transaction.PlatformTransactionManager txManager() {
        return transactionManager;
    }

    private org.springframework.transaction.support.TransactionTemplate txTemplate() {
        return new org.springframework.transaction.support.TransactionTemplate(transactionManager);
    }

    private <T> T asFlowAdmin(UUID tenant, Supplier<T> action) {
        return as(tenant, UUID.randomUUID(), action, FLOW_ADMIN);
    }

    private static <E extends Throwable> E thrown(Runnable action, Class<E> type) {
        Throwable caught = catchThrowable(action::run);
        assertThat(caught).isInstanceOf(type);
        return type.cast(caught);
    }

    private static <T> T as(UUID tenant, UUID user, Supplier<T> action, String... permissions) {
        String[] granted = permissions.length == 0 ? new String[] {"tst.voucher:create"} : permissions;
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(TestPrincipals.user(tenant, user, granted));
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
