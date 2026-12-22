package vn.mep.masterdata.internal.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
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
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;

/**
 * Đề nghị tăng hạn mức công nợ (ADR 0050): tăng là đề nghị chờ người khác duyệt, giảm có hiệu lực ngay, mỗi khách hàng một đề
 * nghị chờ, hạn mức đổi kể từ lúc đề nghị thì không duyệt được, từ chối cần lý do, chỉ người đề nghị tự hủy, cách ly tenant.
 */
@MepIntegrationTest
class CustomerCreditLimitChangeIT {

    private static final String[] MAKER = {
        "masterdata.customer:read", "masterdata.customer:create", "masterdata.customer:update"
    };
    private static final String[] SETTER = {"masterdata.customer:read", "masterdata.customer-credit-limit:update"};
    private static final String[] APPROVER = {
        "masterdata.customer:read",
        "masterdata.customer-credit-limit:update",
        "masterdata.customer-credit-limit:approve"
    };
    private static final String REASON = "Khách hàng tăng sản lượng quý tới";

    @Autowired
    CustomerService customers;

    @Autowired
    CustomerCreditLimitChangeService changes;

    @Test
    void theRequesterCannotDecideTheirOwnIncrease() {
        UUID tenant = TenantFixtures.newTenant();
        UUID requester = UUID.randomUUID();
        Customer customer = customer(tenant, "HM01");
        CustomerCreditLimitChange change = propose(tenant, requester, customer, "40000000");

        // người đề nghị giữ cả quyền duyệt vẫn không tự duyệt hay tự từ chối được (mục 10.3)
        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant, requester, () -> changes.approve(change.requireId(), 0, null), APPROVER),
                MasterDataErrorCode.SELF_APPROVAL);
        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant,
                        requester,
                        () -> changes.reject(change.requireId(), 0, "Tự từ chối đề nghị của mình"),
                        APPROVER),
                MasterDataErrorCode.SELF_APPROVAL);
        // thiếu quyền duyệt thì bị từ chối ở service
        assertThatThrownBy(() -> AsTenantUser.callAsUser(
                        tenant, UUID.randomUUID(), () -> changes.approve(change.requireId(), 0, null), SETTER))
                .isInstanceOf(AccessDeniedException.class);

        assertThat(AsTenantUser.call(tenant, () -> customers.get(customer.requireId()), MAKER)
                        .getCreditLimit())
                .isEqualByComparingTo("0");
        // database chặn lần cuối: người quyết định không trùng người đề nghị
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        "update md.customer_credit_limit_change set status = 'APPROVED', decided_by = created_by,"
                                + " decided_at = now() where id = '" + change.requireId() + "'"))
                .isEqualTo("23514");
    }

    @Test
    void anIncreaseIsRefusedWhenTheLimitChangedSinceItWasProposed() {
        UUID tenant = TenantFixtures.newTenant();
        UUID requester = UUID.randomUUID();
        Customer customer = customer(tenant, "HM02");
        CustomerCreditLimitChange first = propose(tenant, requester, customer, "40000000");
        approve(tenant, first);
        Customer raised = AsTenantUser.call(tenant, () -> customers.get(customer.requireId()), MAKER);

        CustomerCreditLimitChange second = propose(tenant, requester, raised, "90000000");
        assertThat(second.getPreviousLimit()).isEqualByComparingTo("40000000");
        // mỗi khách hàng một đề nghị chờ
        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant,
                        requester,
                        () -> customers.setCreditLimit(
                                raised.requireId(), raised.getVersion(), new BigDecimal("95000000"), REASON),
                        SETTER),
                MasterDataErrorCode.CREDIT_LIMIT_CHANGE_PENDING);
        // giảm có hiệu lực ngay, cả khi đang có đề nghị chờ
        CustomerService.CreditLimitResult lowered = AsTenantUser.call(
                tenant,
                () -> customers.setCreditLimit(
                        raised.requireId(), raised.getVersion(), new BigDecimal("10000000"), null),
                SETTER);
        assertThat(lowered.change()).isNull();
        assertThat(lowered.customer().getCreditLimit()).isEqualByComparingTo("10000000");

        // đề nghị dựa trên hạn mức 40 triệu: duyệt bây giờ là xung đột, hạn mức giữ 10 triệu
        assertCode(() -> approve(tenant, second), MasterDataErrorCode.CREDIT_LIMIT_CHANGE_STALE);
        assertThat(AsTenantUser.call(tenant, () -> customers.get(customer.requireId()), MAKER)
                        .getCreditLimit())
                .isEqualByComparingTo("10000000");
        assertThat(AsTenantUser.call(tenant, () -> changes.get(second.requireId()), SETTER)
                        .getStatus())
                .isEqualTo(CreditLimitChangeStatus.PENDING);
    }

    @Test
    void rejectingNeedsAReasonAndOnlyTheRequesterCancels() {
        UUID tenant = TenantFixtures.newTenant();
        UUID requester = UUID.randomUUID();
        Customer customer = customer(tenant, "HM03");
        CustomerCreditLimitChange change = propose(tenant, requester, customer, "40000000");
        UUID decider = UUID.randomUUID();

        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant, decider, () -> changes.reject(change.requireId(), 0, "ngắn"), APPROVER),
                CommonErrorCode.VALIDATION);
        assertCode(
                () -> AsTenantUser.callAsUser(tenant, decider, () -> changes.cancel(change.requireId(), 0), APPROVER),
                CommonErrorCode.FORBIDDEN);
        CustomerCreditLimitChange rejected = AsTenantUser.callAsUser(
                tenant,
                decider,
                () -> changes.reject(change.requireId(), 0, "  Công nợ quá hạn còn nhiều  "),
                APPROVER);
        assertThat(rejected.getStatus()).isEqualTo(CreditLimitChangeStatus.REJECTED);
        assertThat(rejected.getDecisionNote()).isEqualTo("Công nợ quá hạn còn nhiều");
        // trạng thái cuối: không quyết lại được
        assertCode(
                () -> AsTenantUser.callAsUser(
                        tenant,
                        decider,
                        () -> changes.approve(change.requireId(), rejected.getVersion(), null),
                        APPROVER),
                MasterDataErrorCode.INVALID_STATE);

        CustomerCreditLimitChange again = propose(tenant, requester, customer, "30000000");
        CustomerCreditLimitChange cancelled =
                AsTenantUser.callAsUser(tenant, requester, () -> changes.cancel(again.requireId(), 0), SETTER);
        assertThat(cancelled.getStatus()).isEqualTo(CreditLimitChangeStatus.CANCELLED);
        assertThat(cancelled.getDecidedBy()).isEqualTo(requester);
        // phiên bản cũ là 409
        assertCode(
                () -> AsTenantUser.callAsUser(tenant, requester, () -> changes.cancel(again.requireId(), 0), SETTER),
                CommonErrorCode.CONFLICT);
    }

    @Test
    void anotherTenantSeesNoIncreaseRequest() {
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        Customer customer = customer(tenant, "HM04");
        CustomerCreditLimitChange change = propose(tenant, UUID.randomUUID(), customer, "40000000");

        assertThat(AsTenantUser.call(other, () -> changes.page(null, null, PageRequest.of(0, 5)), APPROVER)
                        .getTotalElements())
                .isZero();
        assertThatThrownBy(() -> AsTenantUser.call(other, () -> changes.get(change.requireId()), APPROVER))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> AsTenantUser.callAsUser(
                        other, UUID.randomUUID(), () -> changes.approve(change.requireId(), 0, null), APPROVER))
                .isInstanceOf(BusinessException.class);
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        other,
                        "select count(*) from md.customer_credit_limit_change where id = '" + change.requireId() + "'"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        other,
                        "insert into md.customer_credit_limit_change (id, tenant_id, customer_id, previous_limit,"
                                + " requested_limit, reason, status, version, created_at, created_by, updated_at,"
                                + " updated_by) values (gen_random_uuid(), '" + tenant + "', '"
                                + customer.requireId() + "', 0, 1, 'x', 'PENDING', 0, now(), gen_random_uuid(),"
                                + " now(), gen_random_uuid())"))
                .isEqualTo("42501");
    }

    private Customer customer(UUID tenant, String code) {
        return AsTenantUser.call(tenant, () -> customers.create(code, "Khách " + code, null, null, 30), MAKER);
    }

    private CustomerCreditLimitChange propose(UUID tenant, UUID requester, Customer customer, String limit) {
        Customer current = AsTenantUser.call(tenant, () -> customers.get(customer.requireId()), MAKER);
        CustomerService.CreditLimitResult result = AsTenantUser.callAsUser(
                tenant,
                requester,
                () -> customers.setCreditLimit(
                        current.requireId(), current.getVersion(), new BigDecimal(limit), REASON),
                SETTER);
        return Objects.requireNonNull(result.change());
    }

    private CustomerCreditLimitChange approve(UUID tenant, CustomerCreditLimitChange change) {
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> changes.approve(change.requireId(), change.getVersion(), "Đồng ý"),
                APPROVER);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
