package vn.mep.masterdata.internal.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Khách hàng và nhà cung cấp (ADR 0028): tạo ở {@code DRAFT}, người khác người tạo và người sửa cuối duyệt thì {@code ACTIVE},
 * ngừng dùng và dùng lại, mã và mã số thuế duy nhất trong tenant, cách ly tenant, quyền ở service, ràng buộc ở database.
 */
@MepIntegrationTest
class PartnerIT {

    private static final String[] CUSTOMER_MAKER = {
        "masterdata.customer:read", "masterdata.customer:create", "masterdata.customer:update"
    };
    private static final String[] CUSTOMER_APPROVER = {"masterdata.customer:read", "masterdata.customer:approve"};
    private static final String[] CUSTOMER_ALL = {
        "masterdata.customer:read",
        "masterdata.customer:create",
        "masterdata.customer:update",
        "masterdata.customer:approve",
        "masterdata.customer:cancel"
    };
    private static final String[] SUPPLIER_ALL = {
        "masterdata.supplier:read",
        "masterdata.supplier:create",
        "masterdata.supplier:update",
        "masterdata.supplier:approve",
        "masterdata.supplier:cancel"
    };
    private static final String[] SUPPLIER_MAKER = {
        "masterdata.supplier:read", "masterdata.supplier:create", "masterdata.supplier:update"
    };
    private static final String[] SUPPLIER_APPROVER = {"masterdata.supplier:read", "masterdata.supplier:approve"};
    private static final String[] SUPPLIER_CREATE_APPROVE = {
        "masterdata.supplier:read", "masterdata.supplier:create", "masterdata.supplier:approve"
    };

    @Autowired
    CustomerService customers;

    @Autowired
    CustomerCreditLimitChangeService changes;

    @Autowired
    SupplierService suppliers;

    // ---------------------------------------------------------------- khách hàng

    @Test
    void aNewCustomerIsDraftUntilAnotherUserApprovesIt() {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        UUID approver = UUID.randomUUID();

        Customer draft = AsTenantUser.callAsUser(
                tenant, maker, () -> customers.create("KH001", "Công ty A", "0101234567", null, 30), CUSTOMER_MAKER);
        assertThat(draft.getStatus()).isEqualTo(PartnerStatus.DRAFT);
        assertThat(draft.getApprovedBy()).isNull();
        assertThat(draft.getCreditLimit()).as("hạn mức đặt riêng, mới tạo là 0").isEqualByComparingTo("0");

        Customer approved = AsTenantUser.callAsUser(
                tenant, approver, () -> customers.approve(draft.requireId(), draft.getVersion()), CUSTOMER_APPROVER);
        assertThat(approved.getStatus()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(approved.getApprovedBy()).isEqualTo(approver);
        assertThat(approved.getApprovedAt()).isNotNull();
    }

    @Test
    void theCreatorAndTheLastEditorCannotApprove() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID editor = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        Customer draft = AsTenantUser.callAsUser(
                tenant, creator, () -> customers.create("KH002", "B", null, null, 0), CUSTOMER_ALL);

        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant, creator, () -> customers.approve(draft.requireId(), draft.getVersion()), CUSTOMER_ALL),
                MasterDataErrorCode.SELF_APPROVAL);

        Customer edited = AsTenantUser.callAsUser(
                tenant,
                editor,
                () -> customers.update(draft.requireId(), draft.getVersion(), "B (sửa)", null, null, 10),
                CUSTOMER_ALL);
        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant, editor, () -> customers.approve(edited.requireId(), edited.getVersion()), CUSTOMER_ALL),
                MasterDataErrorCode.SELF_APPROVAL);
        assertThat(AsTenantUser.callAsUser(
                                tenant,
                                third,
                                () -> customers.approve(edited.requireId(), edited.getVersion()),
                                CUSTOMER_APPROVER)
                        .getStatus())
                .isEqualTo(PartnerStatus.ACTIVE);
    }

    @Test
    void stateChangesFollowTheLifecycleAndUseOptimisticLocking() {
        UUID tenant = TenantFixtures.newTenant();
        Customer draft = AsTenantUser.call(tenant, () -> customers.create("KH003", "C", null, null, 0), CUSTOMER_ALL);

        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> customers.deactivate(draft.requireId(), draft.getVersion()), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> customers.reactivate(draft.requireId(), draft.getVersion()), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);

        Customer active =
                AsTenantUser.call(tenant, () -> customers.approve(draft.requireId(), draft.getVersion()), CUSTOMER_ALL);
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> customers.approve(active.requireId(), active.getVersion()), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> customers.approve(draft.requireId(), draft.getVersion()), CUSTOMER_ALL),
                CommonErrorCode.CONFLICT);

        Customer inactive = AsTenantUser.call(
                tenant, () -> customers.deactivate(active.requireId(), active.getVersion()), CUSTOMER_ALL);
        assertThat(inactive.getStatus()).isEqualTo(PartnerStatus.INACTIVE);
        Customer again = AsTenantUser.call(
                tenant, () -> customers.reactivate(inactive.requireId(), inactive.getVersion()), CUSTOMER_ALL);
        assertThat(again.getStatus()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(again.getApprovedBy()).as("dùng lại không phải duyệt lại").isEqualTo(active.getApprovedBy());
    }

    @Test
    void twoApproversAtOnceApproveExactlyOnce() {
        UUID tenant = TenantFixtures.newTenant();
        Customer draft = AsTenantUser.call(tenant, () -> customers.create("KH004", "D", null, null, 0), CUSTOMER_MAKER);
        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> AsTenantUser.call(
                        tenant, () -> customers.approve(draft.requireId(), draft.getVersion()), CUSTOMER_APPROVER));

        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(o -> !o.isSuccess())
                .singleElement()
                .satisfies(o -> assertThat(o.error()).isInstanceOf(BusinessException.class));
    }

    @Test
    void codeAndTaxCodeAreUniquePerTenantAndFreeInAnotherTenant() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        AsTenantUser.call(a, () -> customers.create("kh10", "E", "0109999999", null, 0), CUSTOMER_MAKER);

        assertCode(
                () -> AsTenantUser.call(a, () -> customers.create("KH10", "Trùng mã", null, null, 0), CUSTOMER_MAKER),
                MasterDataErrorCode.CODE_TAKEN);
        assertCode(
                () -> AsTenantUser.call(
                        a, () -> customers.create("KH11", "Trùng MST", "0109999999", null, 0), CUSTOMER_MAKER),
                MasterDataErrorCode.TAX_CODE_TAKEN);
        assertThat(AsTenantUser.call(b, () -> customers.create("KH10", "E", "0109999999", null, 0), CUSTOMER_MAKER)
                        .getStatus())
                .isEqualTo(PartnerStatus.DRAFT);
        assertThat(AsTenantUser.call(
                                a,
                                () -> suppliers.create(
                                        "KH10", "Cùng mã và MST nhưng là nhà cung cấp", "0109999999", null, 0, null),
                                SUPPLIER_MAKER)
                        .getCode())
                .as("hai bảng riêng: một công ty vừa mua vừa bán có hai bản ghi (ADR 0008)")
                .isEqualTo("KH10");

        Customer other =
                AsTenantUser.call(a, () -> customers.create("KH12", "F", "0108888888", null, 0), CUSTOMER_MAKER);
        assertCode(
                () -> AsTenantUser.call(
                        a,
                        () -> customers.update(other.requireId(), other.getVersion(), "F", "0109999999", null, 0),
                        CUSTOMER_MAKER),
                MasterDataErrorCode.TAX_CODE_TAKEN);
        assertThat(AsTenantUser.call(
                                a,
                                () -> customers.update(
                                        other.requireId(), other.getVersion(), "F", "0108888888", null, 5),
                                CUSTOMER_MAKER)
                        .getPaymentTermDays())
                .as("giữ nguyên mã số thuế của chính mình không phải trùng")
                .isEqualTo(5);
    }

    @Test
    void theDraftQueueListsOnlyDraftsAndOtherTenantsSeeNothing() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        Customer waiting = AsTenantUser.call(a, () -> customers.create("KH20", "Chờ", null, null, 0), CUSTOMER_ALL);
        Customer done = AsTenantUser.call(a, () -> customers.create("KH21", "Xong", null, null, 0), CUSTOMER_ALL);
        AsTenantUser.call(a, () -> customers.approve(done.requireId(), done.getVersion()), CUSTOMER_ALL);

        assertThat(AsTenantUser.call(
                                a,
                                () -> customers
                                        .page(null, PartnerStatus.DRAFT, PageRequest.of(0, 50))
                                        .getContent(),
                                CUSTOMER_ALL)
                        .stream()
                        .map(Customer::getCode)
                        .toList())
                .containsExactly("KH20");
        assertThat(AsTenantUser.call(
                        a,
                        () -> customers.page(null, null, PageRequest.of(0, 50)).getTotalElements(),
                        CUSTOMER_ALL))
                .isEqualTo(2);
        assertThat(AsTenantUser.call(
                        b,
                        () -> customers.page(null, null, PageRequest.of(0, 50)).getTotalElements(),
                        CUSTOMER_ALL))
                .isZero();
        assertCode(
                () -> AsTenantUser.call(b, () -> customers.get(waiting.requireId()), CUSTOMER_ALL),
                CommonErrorCode.NOT_FOUND);
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        b,
                        "update md.customer set name = 'X' where id = '" + waiting.requireId() + "'"))
                .isEqualTo("OK");
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        a,
                        "select count(*) from md.customer where id = '" + waiting.requireId() + "' and name = 'Chờ'"))
                .isEqualTo(1);
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, a, "delete from md.customer where id = '" + waiting.requireId() + "'"))
                .as("không xóa cứng dữ liệu chủ")
                .isEqualTo("42501");
    }

    @Test
    void supplierDraftsAreInvisibleAndImmutableFromAnotherTenant() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        Supplier waiting =
                AsTenantUser.call(a, () -> suppliers.create("NCC20", "Chờ", "0101000020", null, 0, 3), SUPPLIER_ALL);
        String id = waiting.requireId().toString();

        assertThat(AsTenantUser.call(
                        a,
                        () -> suppliers.page(null, null, PageRequest.of(0, 50)).getTotalElements(),
                        SUPPLIER_ALL))
                .isEqualTo(1);
        assertThat(AsTenantUser.call(
                        b,
                        () -> suppliers.page(null, null, PageRequest.of(0, 50)).getTotalElements(),
                        SUPPLIER_ALL))
                .isZero();
        assertCode(
                () -> AsTenantUser.call(b, () -> suppliers.get(waiting.requireId()), SUPPLIER_ALL),
                CommonErrorCode.NOT_FOUND);
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, b, "update md.supplier set name = 'X' where id = '" + id + "'"))
                .isEqualTo("OK");
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        a,
                        "select count(*) from md.supplier where id = '" + id + "' and name = 'Chờ'"))
                .isEqualTo(1);
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, a, "delete from md.supplier where id = '" + id + "'"))
                .as("không xóa cứng dữ liệu chủ")
                .isEqualTo("42501");
        // vế with check của policy: phiên tenant B không ghi được dòng mang tenant A
        String insertAsA =
                "insert into md.%s (id, tenant_id, code, name, payment_term_days, status, draft_editors, version, created_at,"
                        + " created_by, updated_at, updated_by%s) values ('%s', '%s', 'ZZ1', 'Z', 0, 'DRAFT', '{}', 0, now(), '%s', now(), '%s'%s)";
        for (String table : new String[] {"supplier", "customer"}) {
            boolean customer = table.equals("customer");
            String sql = insertAsA.formatted(
                    table,
                    customer ? ", credit_limit" : "",
                    UUID.randomUUID(),
                    a,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    customer ? ", 0" : "");
            assertThat(AsTenantUser.sqlState(MepPostgres.APP, b, sql))
                    .as("insert vào md." + table + " mang tenant khác")
                    .isEqualTo("42501");
        }
    }

    @Test
    void anEditorCannotApproveAfterTheCreatorEditsAgain() {
        // Kịch bản của review: X tạo, Y sửa, X sửa lại; Y (đã sửa) không được duyệt dù không còn là người sửa cuối.
        UUID tenant = TenantFixtures.newTenant();
        UUID x = UUID.randomUUID();
        UUID y = UUID.randomUUID();
        Customer draft =
                AsTenantUser.callAsUser(tenant, x, () -> customers.create("KH30", "A", null, null, 0), CUSTOMER_ALL);
        Customer byY = AsTenantUser.callAsUser(
                tenant,
                y,
                () -> customers.update(draft.requireId(), draft.getVersion(), "A", null, null, 0),
                CUSTOMER_ALL);
        Customer byX = AsTenantUser.callAsUser(
                tenant,
                x,
                () -> customers.update(byY.requireId(), byY.getVersion(), "A", null, "Địa chỉ", 0),
                CUSTOMER_ALL);
        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant, y, () -> customers.approve(byX.requireId(), byX.getVersion()), CUSTOMER_ALL),
                MasterDataErrorCode.SELF_APPROVAL);
    }

    @Test
    void partnerWritesNotifyTheChangeFeed() {
        UUID tenant = TenantFixtures.newTenant();
        Customer c = AsTenantUser.call(tenant, () -> customers.create("KH40", "A", null, null, 0), CUSTOMER_ALL);
        Supplier s = AsTenantUser.call(tenant, () -> suppliers.create("NCC40", "B", null, null, 0, null), SUPPLIER_ALL);
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        tenant,
                        "select count(*) from plt.change_feed where topic = 'md.customer' and entity_id = '"
                                + c.requireId() + "'"))
                .isEqualTo(1);
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        tenant,
                        "select count(*) from plt.change_feed where topic = 'md.supplier' and entity_id = '"
                                + s.requireId() + "'"))
                .isEqualTo(1);
    }

    @Test
    void numbersOutsideTheColumnRangeAreRejectedByTheService() {
        UUID tenant = TenantFixtures.newTenant();
        // 65537 sẽ bị cắt thành 1 nếu chỉ ép kiểu sang smallint
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> suppliers.create("NCC50", "B", null, null, 0, 65537), SUPPLIER_ALL),
                CommonErrorCode.VALIDATION);
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> suppliers.create("NCC51", "B", null, null, 366, null), SUPPLIER_ALL),
                CommonErrorCode.VALIDATION);
        assertCode(
                () -> AsTenantUser.call(tenant, () -> customers.create("KH50", "A", null, null, -1), CUSTOMER_ALL),
                CommonErrorCode.VALIDATION);
    }

    @Test
    void aWrongDraftIsCancelledAndFreesItsCodeAndTaxCode() {
        UUID tenant = TenantFixtures.newTenant();
        Customer wrong = AsTenantUser.call(
                tenant, () -> customers.create("KH60", "Nhập nhầm", "0107777777", null, 0), CUSTOMER_ALL);

        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant, () -> customers.cancel(wrong.requireId(), wrong.getVersion()), CUSTOMER_MAKER))
                .as("quyền hủy là quyền riêng")
                .isInstanceOf(AccessDeniedException.class);
        Customer cancelled =
                AsTenantUser.call(tenant, () -> customers.cancel(wrong.requireId(), wrong.getVersion()), CUSTOMER_ALL);
        assertThat(cancelled.getStatus()).isEqualTo(PartnerStatus.CANCELLED);
        assertThat(cancelled.getApprovedBy()).isNull();

        // cuối đường: không duyệt, không sửa, không ngừng dùng, không dùng lại, không hủy lần hai
        long v = cancelled.getVersion();
        UUID id = cancelled.requireId();
        assertCode(
                () -> AsTenantUser.call(tenant, () -> customers.approve(id, v), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);
        assertCode(
                () -> AsTenantUser.call(tenant, () -> customers.update(id, v, "Sửa", null, null, 0), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);
        assertCode(
                () -> AsTenantUser.call(tenant, () -> customers.deactivate(id, v), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);
        assertCode(
                () -> AsTenantUser.call(tenant, () -> customers.reactivate(id, v), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);
        assertCode(
                () -> AsTenantUser.call(tenant, () -> customers.cancel(id, v), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);

        // mã và mã số thuế được nhả: lập lại đúng bản ghi cần có
        Customer again = AsTenantUser.call(
                tenant, () -> customers.create("kh60", "Nhập đúng", "0107777777", null, 0), CUSTOMER_ALL);
        assertThat(again.getStatus()).isEqualTo(PartnerStatus.DRAFT);

        // bản đã duyệt không hủy được: đã có thể được dùng, chỉ ngừng dùng
        Customer approved =
                AsTenantUser.call(tenant, () -> customers.approve(again.requireId(), again.getVersion()), CUSTOMER_ALL);
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> customers.cancel(approved.requireId(), approved.getVersion()), CUSTOMER_ALL),
                MasterDataErrorCode.INVALID_STATE);
    }

    @Test
    void supplierDraftsCanBeCancelledToo() {
        UUID tenant = TenantFixtures.newTenant();
        Supplier wrong = AsTenantUser.call(
                tenant, () -> suppliers.create("NCC60", "Nhập nhầm", "0108888880", null, 0, null), SUPPLIER_ALL);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant, () -> suppliers.cancel(wrong.requireId(), wrong.getVersion()), SUPPLIER_MAKER))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(AsTenantUser.call(
                                tenant, () -> suppliers.cancel(wrong.requireId(), wrong.getVersion()), SUPPLIER_ALL)
                        .getStatus())
                .isEqualTo(PartnerStatus.CANCELLED);
        assertThat(AsTenantUser.call(
                                tenant,
                                () -> suppliers.create("NCC60", "Nhập đúng", "0108888880", null, 0, 4),
                                SUPPLIER_ALL)
                        .getStatus())
                .isEqualTo(PartnerStatus.DRAFT);
    }

    @Test
    void approvedNameAndTaxCodeAreLockedButAddressAndPaymentTermStayEditable() {
        UUID tenant = TenantFixtures.newTenant();
        UUID approver = UUID.randomUUID();
        Customer draft = AsTenantUser.call(
                tenant, () -> customers.create("KH70", "Công ty A", "0106666666", null, 10), CUSTOMER_MAKER);
        Customer active = AsTenantUser.callAsUser(
                tenant, approver, () -> customers.approve(draft.requireId(), draft.getVersion()), CUSTOMER_APPROVER);

        assertCode(
                () -> AsTenantUser.call(
                        tenant,
                        () -> customers.update(
                                active.requireId(), active.getVersion(), "Công ty B", "0106666666", null, 10),
                        CUSTOMER_MAKER),
                MasterDataErrorCode.FIELD_LOCKED);
        assertCode(
                () -> AsTenantUser.call(
                        tenant,
                        () -> customers.update(
                                active.requireId(), active.getVersion(), "Công ty A", "0105555555", null, 10),
                        CUSTOMER_MAKER),
                MasterDataErrorCode.FIELD_LOCKED);
        assertCode(
                () -> AsTenantUser.call(
                        tenant,
                        () -> customers.update(active.requireId(), active.getVersion(), "Công ty A", null, null, 10),
                        CUSTOMER_MAKER),
                MasterDataErrorCode.FIELD_LOCKED);

        Customer edited = AsTenantUser.call(
                tenant,
                () -> customers.update(
                        active.requireId(), active.getVersion(), "Công ty A", "0106666666", "Hà Nội", 45),
                CUSTOMER_MAKER);
        assertThat(edited.getAddress()).isEqualTo("Hà Nội");
        assertThat(edited.getPaymentTermDays()).isEqualTo(45);
        assertThat(edited.getStatus()).as("sửa liên hệ không đưa về chờ duyệt").isEqualTo(PartnerStatus.ACTIVE);

        // ngừng dùng cũng không mở khóa
        Customer inactive = AsTenantUser.call(
                tenant, () -> customers.deactivate(edited.requireId(), edited.getVersion()), CUSTOMER_MAKER);
        assertCode(
                () -> AsTenantUser.call(
                        tenant,
                        () -> customers.update(
                                inactive.requireId(), inactive.getVersion(), "Đổi tên", "0106666666", "Hà Nội", 45),
                        CUSTOMER_MAKER),
                MasterDataErrorCode.FIELD_LOCKED);
    }

    @Test
    void theCreditLimitHasItsOwnPermission() {
        UUID tenant = TenantFixtures.newTenant();
        Customer draft =
                AsTenantUser.call(tenant, () -> customers.create("KH80", "Hạn mức", null, null, 0), CUSTOMER_MAKER);
        String[] limitOnly = {"masterdata.customer:read", "masterdata.customer-credit-limit:update"};
        String[] limitApprover = {"masterdata.customer:read", "masterdata.customer-credit-limit:approve"};
        String reason = "Khách hàng lâu năm, tăng sản lượng";

        // người có quyền sửa khách hàng (kể cả duyệt) vẫn không đặt được hạn mức
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> customers.setCreditLimit(
                                draft.requireId(), draft.getVersion(), new BigDecimal("1000000"), reason),
                        CUSTOMER_MAKER))
                .isInstanceOf(AccessDeniedException.class);

        // tăng hạn mức là đề nghị chờ duyệt (ADR 0050): hạn mức của khách hàng chưa đổi
        CustomerService.CreditLimitResult proposed = AsTenantUser.call(
                tenant,
                () -> customers.setCreditLimit(
                        draft.requireId(), draft.getVersion(), new BigDecimal("50000000"), reason),
                limitOnly);
        CustomerCreditLimitChange change = Objects.requireNonNull(proposed.change());
        assertThat(proposed.customer().getCreditLimit()).isEqualByComparingTo("0");
        assertThat(change.getStatus()).isEqualTo(CreditLimitChangeStatus.PENDING);

        CustomerCreditLimitChange approved = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> changes.approve(change.requireId(), change.getVersion(), null),
                limitApprover);
        assertThat(approved.getStatus()).isEqualTo(CreditLimitChangeStatus.APPROVED);
        Customer set = AsTenantUser.call(tenant, () -> customers.get(draft.requireId()), CUSTOMER_MAKER);
        assertThat(set.getCreditLimit()).isEqualByComparingTo("50000000");
        assertThat(set.getVersion()).as("ETag tăng theo").isGreaterThan(draft.getVersion());
        assertThat(set.getStatus()).as("đặt hạn mức không đổi trạng thái").isEqualTo(PartnerStatus.DRAFT);

        // đang dùng thì giảm được ngay, không cần duyệt
        Customer active = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> customers.approve(set.requireId(), set.getVersion()),
                CUSTOMER_APPROVER);
        CustomerService.CreditLimitResult lowered = AsTenantUser.call(
                tenant,
                () -> customers.setCreditLimit(
                        active.requireId(), active.getVersion(), new BigDecimal("30000000"), null),
                limitOnly);
        assertThat(lowered.change()).isNull();
        assertThat(lowered.customer().getStatus()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(lowered.customer().getCreditLimit()).isEqualByComparingTo("30000000");

        // phiên bản cũ: 409 do khóa lạc quan
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> customers.setCreditLimit(active.requireId(), active.getVersion(), BigDecimal.ONE, null),
                        limitOnly))
                .isInstanceOf(BusinessException.class);

        // ngừng dùng thì không đặt nữa
        Customer current = lowered.customer();
        Customer inactive = AsTenantUser.call(
                tenant, () -> customers.deactivate(current.requireId(), current.getVersion()), CUSTOMER_MAKER);
        assertCode(
                () -> AsTenantUser.call(
                        tenant,
                        () -> customers.setCreditLimit(
                                inactive.requireId(), inactive.getVersion(), BigDecimal.ONE, null),
                        limitOnly),
                MasterDataErrorCode.INVALID_STATE);
    }

    @Test
    void permissionsAreCheckedAtTheService() {
        UUID tenant = TenantFixtures.newTenant();
        Customer draft = AsTenantUser.call(tenant, () -> customers.create("KH30", "G", null, null, 0), CUSTOMER_MAKER);

        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant, () -> customers.create("KH31", "H", null, null, 0), "masterdata.customer:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant, () -> customers.approve(draft.requireId(), draft.getVersion()), CUSTOMER_MAKER))
                .as("quyền sửa không kèm quyền duyệt")
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() ->
                        AsTenantUser.call(tenant, () -> customers.get(draft.requireId()), "masterdata.supplier:read"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theDatabaseKeepsStatusApprovalAndAmountsConsistent() {
        UUID tenant = TenantFixtures.newTenant();
        String creator = "'00000000-0000-0000-0000-000000000001'";
        String other = "'00000000-0000-0000-0000-000000000002'";

        assertThat(insertCustomer(tenant, "0", "0", "DRAFT", "null", "null")).isEqualTo("OK");
        assertThat(insertCustomer(tenant, "0", "0", "ACTIVE", "null", "null"))
                .as("ACTIVE phải có dấu vết duyệt")
                .isEqualTo("23514");
        assertThat(insertCustomer(tenant, "0", "0", "DRAFT", other, "now()"))
                .as("DRAFT chưa có người duyệt")
                .isEqualTo("23514");
        assertThat(insertCustomer(tenant, "0", "0", "ACTIVE", creator, "now()"))
                .as("người duyệt không là người tạo")
                .isEqualTo("23514");
        assertThat(insertCustomer(tenant, "0", "0", "CANCELLED", "null", "null"))
                .as("bản nháp đã hủy chưa từng có người duyệt")
                .isEqualTo("OK");
        assertThat(insertCustomer(tenant, "0", "0", "CANCELLED", other, "now()"))
                .as("bản đã hủy không mang dấu duyệt")
                .isEqualTo("23514");
        assertThat(insertCustomer(tenant, "0", "0", "DELETED", "null", "null"))
                .as("trạng thái ngoài danh sách")
                .isEqualTo("23514");
        assertThat(insertCustomer(tenant, "-1", "0", "DRAFT", "null", "null"))
                .as("hạn mức không âm")
                .isEqualTo("23514");
        assertThat(insertCustomer(tenant, "0", "366", "DRAFT", "null", "null"))
                .as("điều khoản tối đa 365 ngày")
                .isEqualTo("23514");
    }

    private static String insertCustomer(
            UUID tenant, String creditLimit, String termDays, String status, String approvedBy, String approvedAt) {
        return AsTenantUser.sqlState(
                MepPostgres.APP,
                tenant,
                "insert into md.customer (id, tenant_id, code, name, credit_limit, payment_term_days, status, approved_by,"
                        + " approved_at, draft_editors, version, created_at, created_by, updated_at, updated_by) values (gen_random_uuid(), '"
                        + tenant + "', 'DB-" + UUID.randomUUID() + "', 'X', " + creditLimit + ", " + termDays + ", '"
                        + status
                        + "', " + approvedBy + ", " + approvedAt
                        + ", '{}', 0, now(), '00000000-0000-0000-0000-000000000001', now(), gen_random_uuid())");
    }

    // ---------------------------------------------------------------- nhà cung cấp

    @Test
    void aNewSupplierIsDraftUntilAnotherUserApprovesIt() {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        Supplier draft = AsTenantUser.callAsUser(
                tenant,
                maker,
                () -> suppliers.create("NCC001", "Nhà cung cấp A", "0201234567", "Hải Phòng", 45, 4),
                SUPPLIER_CREATE_APPROVE);
        assertThat(draft.getStatus()).isEqualTo(PartnerStatus.DRAFT);
        assertThat(draft.getRating()).isEqualTo(4);

        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant,
                        maker,
                        () -> suppliers.approve(draft.requireId(), draft.getVersion()),
                        SUPPLIER_CREATE_APPROVE),
                MasterDataErrorCode.SELF_APPROVAL);
        Supplier approved = AsTenantUser.call(
                tenant, () -> suppliers.approve(draft.requireId(), draft.getVersion()), SUPPLIER_APPROVER);
        assertThat(approved.getStatus()).isEqualTo(PartnerStatus.ACTIVE);

        Supplier inactive = AsTenantUser.call(
                tenant, () -> suppliers.deactivate(approved.requireId(), approved.getVersion()), SUPPLIER_MAKER);
        assertThat(inactive.getStatus()).isEqualTo(PartnerStatus.INACTIVE);
        assertCode(
                () -> AsTenantUser.call(
                        tenant,
                        () -> suppliers.approve(inactive.requireId(), inactive.getVersion()),
                        SUPPLIER_APPROVER),
                MasterDataErrorCode.INVALID_STATE);
    }

    @Test
    void supplierCodeTaxCodeRatingAndPermissionsAreChecked() {
        UUID tenant = TenantFixtures.newTenant();
        AsTenantUser.call(tenant, () -> suppliers.create("ncc10", "A", "0301111111", null, 0, null), SUPPLIER_MAKER);

        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> suppliers.create("NCC10", "B", null, null, 0, null), SUPPLIER_MAKER),
                MasterDataErrorCode.CODE_TAKEN);
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> suppliers.create("NCC11", "C", "0301111111", null, 0, null), SUPPLIER_MAKER),
                MasterDataErrorCode.TAX_CODE_TAKEN);
        assertThat(
                        AsTenantUser.sqlState(
                                MepPostgres.APP,
                                tenant,
                                "insert into md.supplier (id, tenant_id, code, name, payment_term_days, rating, status, draft_editors, version,"
                                        + " created_at, created_by, updated_at, updated_by) values (gen_random_uuid(), '"
                                        + tenant
                                        + "', 'R6', 'X', 0, 6, 'DRAFT', '{}', 0, now(), gen_random_uuid(), now(), gen_random_uuid())"))
                .as("đánh giá chỉ từ 1 đến 5")
                .isEqualTo("23514");
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant, () -> suppliers.page(null, null, PageRequest.of(0, 5)), "masterdata.customer:read"))
                .isInstanceOf(AccessDeniedException.class);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
