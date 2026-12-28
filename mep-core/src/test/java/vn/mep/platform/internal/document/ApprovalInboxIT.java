package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.document.ApprovalInboxService.ApprovalInboxItem;
import vn.mep.platform.internal.document.DocumentApprovalService.DocumentApproval;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherService;

/**
 * Hàng chờ duyệt, trạng thái duyệt và chứng từ của tôi (ADR 0073). Điều quan trọng nhất: hàng chờ và nút duyệt <b>luôn trùng</b> với kết
 * quả bấm duyệt thật, ở mọi loại người và mọi tình trạng của chứng từ.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class ApprovalInboxIT {

    private static final String APPROVE = "tst.voucher:approve";
    private static final String READ = "tst.voucher:read";
    private static final String EXCEPTION = "platform.separation-exception:approve";
    private static final String TYPE = SampleVoucher.DOCUMENT_TYPE;

    @Autowired
    SampleVoucherService vouchers;

    @Autowired
    ApprovalInboxService inbox;

    @Autowired
    DocumentApprovalService approvals;

    @Autowired
    ApprovalFlowService flows;

    @Autowired
    AccessService access;

    @Autowired
    TenantSettingService settings;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    MockMvc mvc;

    private UUID tenant = UUID.randomUUID();
    /** Riêng cho mỗi lần chạy: id đơn vị là khóa chính chung của mọi doanh nghiệp. */
    private UUID unit = UUID.randomUUID();

    /** Cấp trên của {@link #unit}. */
    private UUID company = UUID.randomUUID();

    private final UUID admin = UUID.randomUUID();
    private final UUID creator = UUID.randomUUID();

    /** Chạy sau khi context đã migrate: khởi tạo ở trường thì hỏng khi lớp này chạy đầu tiên. */
    @BeforeEach
    void newTenant() {
        tenant = TenantFixtures.newTenant();
        company = UUID.randomUUID();
        unit = TenantFixtures.newBranch(tenant, company);
    }

    @Test
    void theInboxAndTheButtonAlwaysAgreeWithActuallyApproving() {
        UUID first = role("Trưởng phòng");
        UUID second = role("Giám đốc");
        UUID elsewhere = UUID.randomUUID();
        Map<String, UUID> people = new LinkedHashMap<>();
        people.put("người lập", creator);
        people.put("người sửa", holder(first, null));
        people.put("người trình", holder(first, null));
        people.put("người trả về", holder(first, null));
        people.put("cấp 1 cả doanh nghiệp", holder(first, null));
        people.put("cấp 1 đúng đơn vị", holder(first, unit));
        people.put("cấp 1 đơn vị cấp trên", holder(first, company));
        people.put("cấp 1 đơn vị khác", holder(first, elsewhere));
        people.put("cấp 2", holder(second, null));
        UUID both = holder(first, null);
        assign(both, second, null);
        people.put("giữ cả hai cấp", both);
        UUID disabled = holder(first, null);
        sql("update plt.app_user set status = 'DISABLED' where id = :id", disabled);
        people.put("hồ sơ đã khóa", disabled);
        people.put("không có vai trò", UUID.randomUUID());

        // Đi qua mọi tay: sửa, trình hộ, trả về, trình lại.
        UUID handled = create("SV-A", "1000");
        long version = version(handled);
        as(people.get("người sửa"), () -> vouchers.changeAmount(handled, version, new BigDecimal("2000")));
        as(people.get("người trình"), () -> vouchers.submit(handled));
        as(people.get("người trả về"), () -> vouchers.returnToDraft(handled));
        as(creator, () -> vouchers.submit(handled));

        List<String> seen = new ArrayList<>();
        seen.addAll(compare("không có luồng", handled, people));

        UUID flow = flow(TYPE, "Hai cấp", first, second);
        seen.addAll(compare("chờ cấp 1", handled, people));

        as(people.get("giữ cả hai cấp"), () -> vouchers.approve(handled));
        seen.addAll(compare("chờ cấp 2", handled, people));

        // Luồng rút còn một cấp khi chứng từ đã qua cấp 1: vẫn đòi vai trò của cấp cuối mới.
        sql("delete from plt.approval_flow_level where flow_id = :id and level_no = 2", flow);
        seen.addAll(compare("luồng bị rút cấp", handled, people));

        // Chứng từ đòi luồng đã cấu hình, luồng bị ngừng dùng sau lúc trình.
        UUID special = flow(SampleVoucher.EXCEPTION_FLOW_TYPE, "Ngoại lệ", first);
        UUID exceptional = create("EXC-A", "1000");
        as(creator, () -> vouchers.submit(exceptional));
        seen.addAll(compare("luồng riêng", exceptional, people));
        sql("update plt.approval_flow set active = false where id = :id", special);
        seen.addAll(compare("luồng riêng đã ngừng", exceptional, people));

        // Đủ mọi lý do mới chứng tỏ phép so ở trên không rỗng.
        assertThat(seen)
                .contains("null", "SELF", "EDITED", "SUBMITTED", "RETURNED", "OTHER_LEVEL", "ROLE", "FLOW_MISSING");
    }

    /** So ba nơi cho từng người; trả các lý do đã gặp. */
    private List<String> compare(String when, UUID voucher, Map<String, UUID> people) {
        List<String> reasons = new ArrayList<>();
        people.forEach((name, person) -> {
            String who = when + " / " + name;
            ErrorCode refusal = tryApprove(person, voucher);
            boolean listed = as(person, () -> inbox.inbox(200)).items().stream()
                    .map(ApprovalInboxItem::id)
                    .toList()
                    .contains(voucher);
            DocumentApproval state = as(person, () -> approvals.of(TYPE, voucher));
            assertThat(listed).as("%s: hàng chờ, lõi trả %s", who, refusal).isEqualTo(refusal == null);
            assertThat(state.canApprove()).as("%s: nút duyệt", who).isEqualTo(refusal == null);
            assertThat(state.blockedReason() == null).as("%s: lý do", who).isEqualTo(refusal == null);
            if (refusal != null) {
                String expected = switch (String.valueOf(state.blockedReason())) {
                    case "SELF" -> "MEP-PLT-SELF-APPROVAL";
                    case "EDITED", "SUBMITTED", "RETURNED", "OTHER_LEVEL" -> "MEP-PLT-SEPARATION-VIOLATION";
                    case "ROLE" -> "MEP-PLT-APPROVER-NOT-ELIGIBLE";
                    default -> "MEP-PLT-APPROVAL-FLOW-MISSING";
                };
                assertThat(refusal.code()).as(who).isEqualTo(expected);
            }
            reasons.add(String.valueOf(state.blockedReason()));
        });
        return reasons;
    }

    /** Bấm duyệt thật rồi hoàn tác; trả mã lỗi, null là duyệt được. */
    private @Nullable ErrorCode tryApprove(UUID person, UUID voucher) {
        return as(
                person,
                () -> tx.execute(status -> {
                    status.setRollbackOnly();
                    try {
                        vouchers.approve(voucher);
                        return null;
                    } catch (BusinessException e) {
                        return e.errorCode();
                    }
                }));
    }

    @Test
    void theDirectorExceptionIsOfferedExactlyWhenItWorks() {
        UUID voucher = create("SV-B", "1000");
        UUID director = UUID.randomUUID();
        long version = version(voucher);
        as(director, () -> vouchers.changeAmount(voucher, version, new BigDecimal("3000")));
        as(creator, () -> vouchers.submit(voucher));

        assertThat(as(director, () -> approvals.of(TYPE, voucher), APPROVE, EXCEPTION)
                        .exceptionAllowed())
                .as("doanh nghiệp chưa bật")
                .isFalse();
        as(
                admin,
                () -> settings.update(TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED, "true", null),
                "platform.tenant-setting:update",
                "platform.tenant-setting:read");
        assertThat(as(director, () -> approvals.of(TYPE, voucher), APPROVE).exceptionAllowed())
                .as("thiếu quyền ngoại lệ")
                .isFalse();
        DocumentApproval state = as(director, () -> approvals.of(TYPE, voucher), APPROVE, EXCEPTION);
        assertThat(state.exceptionAllowed()).isTrue();
        assertThat(state.canApprove()).isFalse();
        assertThat(state.blockedReason()).isEqualTo(ApprovalBlocker.EDITED);
        assertThat(state.mfaRequired()).as("duyệt bằng ngoại lệ đòi hai lớp").isTrue();
        as(director, () -> vouchers.approve(voucher, "Giám đốc duyệt vì cần gấp"), APPROVE, EXCEPTION);
    }

    /** Quyền giao ở đơn vị khác thì không thấy việc; giao ở đơn vị cấp trên thì thấy việc của cấp dưới. */
    @Test
    void theInboxFollowsTheScopeOfThePermission() {
        UUID parent = UUID.randomUUID();
        UUID child = TenantFixtures.newBranch(tenant, parent);
        UUID stranger = TenantFixtures.newBranch(tenant, parent);
        UUID voucher = as(
                        creator,
                        () -> vouchers.create(child, LocalDate.of(2026, 3, 15), "SV-C", new BigDecimal("1000")))
                .requireId();
        as(creator, () -> vouchers.submit(voucher));

        assertThat(idsFor(scoped(parent))).containsExactly(voucher);
        assertThat(idsFor(scoped(child))).containsExactly(voucher);
        assertThat(idsFor(scoped(stranger))).isEmpty();
        assertThatThrownBy(() -> as(scoped(stranger), () -> approvals.of(TYPE, voucher)))
                .as("không xem được, không duyệt được: như không có")
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
        MepAuthenticationToken reader = scoped(new PermissionGrant(APPROVE, stranger), new PermissionGrant(READ, null));
        DocumentApproval state = as(reader, () -> approvals.of(TYPE, voucher));
        assertThat(state.blockedReason()).isEqualTo(ApprovalBlocker.SCOPE);
        assertThat(state.canReturn()).isFalse();
        assertThat(idsFor(TestPrincipals.newUser(tenant, READ))).isEmpty();
    }

    @Test
    void theApiReturnsTheOldestFirstAndCountsBeyondTheLimit() throws Exception {
        UUID submittedLater = create("SV-D1", "1000");
        UUID waitingLonger = create("SV-D2", "2000");
        as(creator, () -> vouchers.submit(waitingLonger));
        clock.advance(Duration.ofMinutes(5));
        as(creator, () -> vouchers.submit(submittedLater));
        var approver = authentication(TestPrincipals.newUser(tenant, APPROVE));

        mvc.perform(get("/api/approvals/inbox?limit=1").with(approver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(waitingLonger.toString()))
                .andExpect(jsonPath("$.items[0].type").value(TYPE))
                .andExpect(jsonPath("$.items[0].summary").value("SV-D2"))
                .andExpect(jsonPath("$.items[0].amount").value("2000"))
                .andExpect(jsonPath("$.items[0].requestedBy").value(creator.toString()))
                .andExpect(jsonPath("$.items[0].currentLevel").value(1))
                .andExpect(jsonPath("$.items[0].totalLevels").value(1))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.more").value(false));
        mvc.perform(get("/api/approvals/inbox/count").with(approver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2));
        mvc.perform(get("/api/approvals/inbox?limit=201").with(approver))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"));
        // Người không giữ quyền duyệt nào nhận danh sách rỗng, không phải lỗi.
        mvc.perform(get("/api/approvals/inbox/count")
                        .with(authentication(TestPrincipals.newUser(tenant, "sales.order:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void theApprovalStateNeedsThePermissionToSeeTheDocument() throws Exception {
        UUID voucher = create("SV-E", "1000");
        String uri = "/api/documents/" + TYPE + "/" + voucher + "/approval";

        mvc.perform(get(uri).with(authentication(TestPrincipals.newUser(tenant, READ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.createdBy").value(creator.toString()))
                .andExpect(jsonPath("$.currentLevel").doesNotExist())
                .andExpect(jsonPath("$.canApprove").value(false));
        mvc.perform(get(uri).with(authentication(TestPrincipals.newUser(tenant, "sales.order:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/documents/" + TYPE + "/" + UUID.randomUUID() + "/approval")
                        .with(authentication(TestPrincipals.newUser(tenant, READ))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/documents/NOTHING/" + voucher + "/approval")
                        .with(authentication(TestPrincipals.newUser(tenant, READ))))
                .andExpect(status().isNotFound());
        // Doanh nghiệp khác thì như không có.
        mvc.perform(get(uri).with(authentication(TestPrincipals.newUser(TenantFixtures.TENANT_B, READ))))
                .andExpect(status().isNotFound());
    }

    @Test
    void myDocumentsAreSplitByWhatIHaveToDo() throws Exception {
        UUID draft = create("SV-F1", "1000");
        UUID returned = create("SV-F2", "1000");
        UUID pending = create("SV-F3", "1000");
        as(creator, () -> vouchers.submit(returned));
        UUID reviewer = UUID.randomUUID();
        as(reviewer, () -> vouchers.returnToDraft(returned, "Thiếu hóa đơn"));
        as(creator, () -> vouchers.submit(pending));
        as(UUID.randomUUID(), () -> vouchers.create("SV-F4", new BigDecimal("1000")));
        var me = authentication(TestPrincipals.user(tenant, creator, "tst.voucher:create"));

        mvc.perform(get("/api/documents/mine?state=DRAFT").with(me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(draft.toString()));
        mvc.perform(get("/api/documents/mine?state=RETURNED").with(me))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(returned.toString()))
                .andExpect(jsonPath("$.items[0].returnedBy").value(reviewer.toString()))
                .andExpect(jsonPath("$.items[0].returnComment").value("Thiếu hóa đơn"));
        mvc.perform(get("/api/documents/mine?state=PENDING").with(me))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(pending.toString()))
                .andExpect(jsonPath("$.items[0].returnComment").doesNotExist());
        mvc.perform(get("/api/documents/mine?state=ALL").with(me)).andExpect(status().isBadRequest());

        // Trình lại rồi thì hết "bị trả về".
        as(creator, () -> vouchers.submit(returned));
        mvc.perform(get("/api/documents/mine?state=RETURNED").with(me))
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void theDocumentLabelHidesTheSummaryFromThoseWhoCannotReadIt() throws Exception {
        UUID voucher = create("SV-G", "1000");
        as(creator, () -> vouchers.submit(voucher));
        as(UUID.randomUUID(), () -> vouchers.approve(voucher));
        String uri = "/api/labels/DOCUMENT?ids=" + voucher;

        mvc.perform(get(uri).with(authentication(TestPrincipals.newUser(tenant, READ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value(org.hamcrest.Matchers.startsWith("SV-2026-")))
                .andExpect(jsonPath("$[0].name").value("SV-G"));
        mvc.perform(get(uri).with(authentication(TestPrincipals.newUser(tenant, "sales.order:read"))))
                .andExpect(jsonPath("$[0].code").value(org.hamcrest.Matchers.startsWith("SV-2026-")))
                .andExpect(jsonPath("$[0].name").value(""));
    }

    // ---- trợ giúp ----

    private MepAuthenticationToken scoped(UUID orgUnit) {
        return scoped(new PermissionGrant(APPROVE, orgUnit));
    }

    private MepAuthenticationToken scoped(PermissionGrant... grants) {
        UUID user = UUID.randomUUID();
        return new MepAuthenticationToken(new CurrentUser(user, tenant, "user-" + user, "user", Set.of(grants)));
    }

    private List<UUID> idsFor(MepAuthenticationToken token) {
        return as(token, () -> inbox.inbox(200)).items().stream()
                .map(ApprovalInboxItem::id)
                .toList();
    }

    private UUID create(String code, String amount) {
        return as(creator, () -> vouchers.create(unit, LocalDate.of(2026, 3, 15), code, new BigDecimal(amount)))
                .requireId();
    }

    private UUID role(String name) {
        return as(admin, () -> access.createRole(name + " " + UUID.randomUUID(), null, Set.of()), accessAdmin())
                .role()
                .requireId();
    }

    private UUID holder(UUID role, @Nullable UUID orgUnit) {
        UUID user = UUID.randomUUID();
        as(admin, () -> access.registerUser(user, "Người dùng " + user), accessAdmin());
        assign(user, role, orgUnit);
        return user;
    }

    private void assign(UUID user, UUID role, @Nullable UUID orgUnit) {
        if (orgUnit != null) {
            TenantFixtures.ensureOrgUnit(tenant, orgUnit);
        }
        as(admin, () -> access.assignRole(user, role, orgUnit, null), accessAdmin());
    }

    private UUID flow(String type, String name, UUID... roles) {
        return as(
                        admin,
                        () -> flows.create(type, name, null, null, 0, true, List.of(roles)),
                        "platform.approval-flow:create",
                        "platform.approval-flow:read")
                .flow()
                .requireId();
    }

    private static String[] accessAdmin() {
        return new String[] {
            "platform.role:read", "platform.role:create", "platform.user:create", "platform.user-role:create"
        };
    }

    private void sql(String statement, UUID id) {
        as(admin, () -> tx.execute(status -> jdbc.sql(statement).param("id", id).update()));
    }

    private long version(UUID id) {
        return as(
                admin,
                () -> tx.execute(status -> jdbc.sql("select version from tst.sample_voucher where id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()));
    }

    private <T> T as(UUID user, Supplier<T> action, String... permissions) {
        String[] granted = permissions.length == 0
                ? new String[] {APPROVE, READ, "tst.voucher:create", "tst.voucher:update"}
                : permissions;
        return as(TestPrincipals.user(tenant, user, granted), action);
    }

    private static <T> T as(MepAuthenticationToken token, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(token);
        SecurityContextHolder.setContext(context);
        CurrentUser user = (CurrentUser) token.getPrincipal();
        try {
            return TenantContext.callAs(user.tenantId(), user.userId(), action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
