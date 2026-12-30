package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.document.SeparationExceptionReport;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherService;

/**
 * Tách nhiệm của người duyệt (mục 10.3, ADR 0022) trên PostgreSQL thật qua {@link SampleVoucher} (mức mặc định
 * {@code FULL}): người đã sửa, trình, trả về chứng từ không duyệt được; lịch sử ghi đúng một dòng sửa mỗi người mỗi transaction
 * và mất theo khi rollback; ngoại lệ của Giám đốc cần đủ bốn điều kiện và luôn lên báo cáo hậu kiểm. Mỗi test dùng tenant
 * và người dùng riêng.
 */
@MepIntegrationTest
class DocumentSeparationIT {

    private static final UUID ORG_UNIT = SampleVoucherService.ORG_UNIT;
    private static final String EXCEPTION_PERMISSION = "platform.separation-exception:approve";

    @Autowired
    SampleVoucherService service;

    @Autowired
    TenantSettingService settings;

    @Autowired
    SeparationExceptionReport report;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    // ---- người đã làm gì thì không duyệt được ----

    @Test
    void editorOfAVoucherCannotApproveIt() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID editor = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        SampleVoucher voucher = create(tenant, creator);
        UUID id = voucher.requireId();

        as(tenant, editor, () -> service.addLine(id, version(voucher), 1, BigDecimal.ONE, new BigDecimal("1000")));
        as(tenant, creator, () -> service.submit(id));

        BusinessException refused = refusedApproval(tenant, editor, id);
        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(refused.violations()).hasSize(1);
        assertThat(refused.violations().get(0).message()).contains("sửa");
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");

        assertThat(as(tenant, other, () -> service.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void approverWhoReturnedTheVoucherApprovesItAfterItIsResubmitted() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID returner = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();

        as(tenant, creator, () -> service.submit(id));
        as(tenant, returner, () -> service.returnToDraft(id));
        as(tenant, creator, () -> service.submit(id));

        assertThat(as(tenant, returner, () -> service.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void approverWhoReturnedTheVoucherAndThenEditedItCannotApprove() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID returner = UUID.randomUUID();
        SampleVoucher voucher = create(tenant, creator);
        UUID id = voucher.requireId();

        as(tenant, creator, () -> service.submit(id));
        as(tenant, returner, () -> service.returnToDraft(id));
        as(tenant, returner, () -> service.addLine(id, currentVersion(tenant, id), 1, BigDecimal.ONE, BigDecimal.TEN));
        as(tenant, creator, () -> service.submit(id));

        BusinessException refused = refusedApproval(tenant, returner, id);
        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(refused.violations())
                .singleElement()
                .satisfies(v -> assertThat(v.message()).contains("sửa"));
    }

    @Test
    void someoneWhoSubmittedForTheCreatorCannotApprove() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID submitter = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();

        as(tenant, submitter, () -> service.submit(id));

        assertThat(refusedApproval(tenant, submitter, id).errorCode())
                .isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
    }

    @Test
    void creatorStillCannotSelfApproveWithAnException() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();
        as(tenant, creator, () -> service.submit(id));

        BusinessException refused = catchThrowableOfType(
                BusinessException.class,
                () -> as(tenant, creator, () -> service.approve(id, "Giám đốc tự duyệt vì cần gấp lắm")));

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.SELF_APPROVAL);
    }

    @Test
    void approvingAfterOnlyLoadingWithAVersionBumpIsNotAnEdit() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID reviewer = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();
        as(tenant, creator, () -> service.submit(id));

        // Nạp bằng khóa tăng phiên bản (cách module nghiệp vụ nạp chứng từ để sửa dòng) mà không đổi gì: chỉ tăng
        // version.
        asRun(tenant, reviewer, () -> service.lockOnly(id));

        assertThat(eventActions(tenant, id, reviewer)).isEmpty();
        assertThat(as(tenant, reviewer, () -> service.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    // ---- lịch sử ----

    @Test
    void manyEditsInOneTransactionByOnePersonWriteOneEditEvent() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID editor = UUID.randomUUID();
        SampleVoucher voucher = create(tenant, creator);
        UUID id = voucher.requireId();

        as(tenant, editor, () -> service.addTwoLines(id, version(voucher)));

        assertThat(eventActions(tenant, id, editor)).containsExactly("EDIT");
    }

    @Test
    void rolledBackEditLeavesNoEvent() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID editor = UUID.randomUUID();
        SampleVoucher voucher = create(tenant, creator);
        UUID id = voucher.requireId();

        Throwable thrown =
                catchThrowable(() -> asRun(tenant, editor, () -> service.addLineThenFail(id, version(voucher))));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(eventActions(tenant, id, editor)).isEmpty();
    }

    @Test
    void historyRecordsSubmitReturnAndApproveInOrder() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();

        as(tenant, creator, () -> service.submit(id));
        as(tenant, approver, () -> service.returnToDraft(id));
        as(tenant, creator, () -> service.submit(id));
        UUID second = UUID.randomUUID();
        as(tenant, second, () -> service.approve(id));

        List<String> actions = tx(
                tenant,
                () -> jdbc.sql("select action || coalesce(':' || level_no, '') from plt.document_event"
                                + " where document_id = :id order by seq")
                        .param("id", id)
                        .query(String.class)
                        .list());
        assertThat(actions).containsExactly("SUBMIT", "RETURN", "SUBMIT", "APPROVE:1");
    }

    @Test
    void editingTheVoucherItselfCountsAsAnEdit() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID editor = UUID.randomUUID();
        SampleVoucher voucher = create(tenant, creator);
        UUID id = voucher.requireId();

        as(
                tenant,
                editor,
                () -> service.changeAmount(id, version(voucher), new BigDecimal("7000")),
                "tst.voucher:update");
        as(tenant, creator, () -> service.submit(id));

        assertThat(eventActions(tenant, id, editor)).containsExactly("EDIT");
        assertThat(refusedApproval(tenant, editor, id).errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        // Trình, trả về và duyệt chỉ đổi trạng thái, không phải sửa nội dung: người trả về không có dòng EDIT.
        UUID returner = UUID.randomUUID();
        as(tenant, returner, () -> service.returnToDraft(id));
        assertThat(eventActions(tenant, id, returner)).containsExactly("RETURN");
        assertThat(eventActions(tenant, id, creator)).containsExactly("SUBMIT");
    }

    // ---- lịch sử chỉ thêm và cách ly tenant ----

    @Test
    void anotherTenantCannotReadOrWriteTheHistory() {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();
        UUID id = create(tenantA, UUID.randomUUID()).requireId();
        as(tenantA, UUID.randomUUID(), () -> service.submit(id));

        long seenByB = tx(
                tenantB,
                () -> jdbc.sql("select count(*) from plt.document_event where document_id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single());
        Throwable forged = catchThrowable(() -> tx(
                tenantB,
                () -> jdbc.sql("insert into plt.document_event (id, tenant_id, document_type, document_id, action,"
                                + " actor_id, occurred_at) values (:id, :tenant, 'X', :doc, 'EDIT', :actor, now())")
                        .param("id", UUID.randomUUID())
                        .param("tenant", tenantA)
                        .param("doc", id)
                        .param("actor", UUID.randomUUID())
                        .update()));

        assertThat(seenByB).isZero();
        assertThat(SqlStates.of(forged)).isEqualTo("42501");
        assertThat(eventActions(tenantA, id, TenantContext.SYSTEM_USER_ID)).isEmpty();
    }

    @Test
    void historyAndExceptionTablesAreAppendOnly() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        enableException(tenant);
        UUID id = pendingEditedBy(tenant, creator, director);
        as(
                tenant,
                director,
                () -> service.approve(id, "Doanh nghiệp chỉ có hai người, đã đối chiếu"),
                EXCEPTION_PERMISSION);

        for (String[] spec :
                new String[][] {{"plt.document_event", "actor_id"}, {"plt.separation_exception", "approver_id"}}) {
            String table = spec[0];
            String column = spec[1];
            Throwable update = catchThrowable(() -> tx(
                    tenant,
                    () -> jdbc.sql("update " + table + " set " + column + " = " + column + " where document_id = :id")
                            .param("id", id)
                            .update()));
            Throwable delete = catchThrowable(() -> tx(
                    tenant,
                    () -> jdbc.sql("delete from " + table + " where document_id = :id")
                            .param("id", id)
                            .update()));
            assertThat(SqlStates.of(update)).as(table + " update bởi mep_app").isEqualTo("42501");
            assertThat(SqlStates.of(delete)).as(table + " delete bởi mep_app").isEqualTo("42501");
            // Chủ bảng có quyền nhưng trigger plt.append_only() chặn (MEP03), kể cả truncate.
            assertThat(ownerSqlState(
                            tenant,
                            "update " + table + " set " + column + " = " + column + " where document_id = '" + id
                                    + "'"))
                    .as(table + " update bởi mep_owner")
                    .isEqualTo("MEP03");
            assertThat(ownerSqlState(tenant, "delete from " + table + " where document_id = '" + id + "'"))
                    .as(table + " delete bởi mep_owner")
                    .isEqualTo("MEP03");
            assertThat(ownerSqlState(tenant, "truncate " + table))
                    .as(table + " truncate bởi mep_owner")
                    .isEqualTo("MEP03");
        }
        assertThat(exceptionCount(tenant, id)).isEqualTo(1);
    }

    // ---- ngoại lệ của Giám đốc ----

    @Test
    void exceptionIsRefusedWhileTheTenantHasNotEnabledIt() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        UUID id = pendingEditedBy(tenant, creator, director);

        BusinessException refused =
                refusedException(tenant, director, id, "Cần duyệt gấp trong ngày hôm nay", EXCEPTION_PERMISSION);

        assertThat(refused.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(refused.getMessage()).contains("chưa bật");
        assertThat(exceptionCount(tenant, id)).isZero();
    }

    @Test
    void exceptionNeedsThePermissionAndAReasonOfRightLength() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        enableException(tenant);
        UUID id = pendingEditedBy(tenant, creator, director);

        BusinessException noPermission = refusedException(tenant, director, id, "Cần duyệt gấp trong ngày hôm nay");
        BusinessException tooShort = refusedException(tenant, director, id, "gấp", EXCEPTION_PERMISSION);
        BusinessException tooLong = refusedException(tenant, director, id, "x".repeat(501), EXCEPTION_PERMISSION);

        assertThat(noPermission.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(tooShort.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(tooLong.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION);
        assertThat(exceptionCount(tenant, id)).isZero();
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void directorApprovesWithAnExceptionAndItReachesTheReport() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        enableException(tenant);
        UUID id = pendingEditedBy(tenant, creator, director);

        DocumentStatus status = as(
                tenant,
                director,
                () -> service.approve(id, "  Doanh nghiệp chỉ có hai người, đã đối chiếu với chứng từ gốc  "),
                EXCEPTION_PERMISSION);

        assertThat(status).isEqualTo(DocumentStatus.APPROVED);
        assertThat(statusOf(tenant, id)).isEqualTo("APPROVED");
        assertThat(exceptionCount(tenant, id)).isEqualTo(1);
        // ADR 0026: dấu ngoại lệ là cột riêng, cột ý kiến để dành cho người dùng (ở đây không nhập ý kiến).
        var approveRow = tx(
                tenant,
                () -> jdbc.sql("select comment, separation_exception from plt.document_event"
                                + " where document_id = :id and action = 'APPROVE'")
                        .param("id", id)
                        .query((rs, n) -> java.util.Map.entry(
                                java.util.Optional.ofNullable(rs.getString("comment")),
                                rs.getBoolean("separation_exception")))
                        .single());
        assertThat(approveRow.getKey()).isEmpty();
        assertThat(approveRow.getValue()).isTrue();

        var page = as(
                tenant,
                UUID.randomUUID(),
                () -> report.page(
                        null,
                        null,
                        null,
                        director,
                        PageRequest.of(0, 20, Sort.by("approvedAt").descending())),
                "platform.separation-exception:read");
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).documentId()).isEqualTo(id);
        assertThat(page.getContent().get(0).conflicts()).isEqualTo("EDIT");
        assertThat(page.getContent().get(0).reason()).startsWith("Doanh nghiệp chỉ có hai người");
        assertThat(page.getContent().get(0).approverId()).isEqualTo(director);
    }

    /** ADR 0023: nhánh ngoại lệ kiểm quyền bằng code nên không có step-up của @PreAuthorize; khung chứng từ tự đòi MFA. */
    @Test
    void approvingWithAnExceptionNeedsTwoFactorLogin() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        enableException(tenant);
        UUID id = pendingEditedBy(tenant, creator, director);

        Throwable stepUp = catchThrowable(() -> asWithoutMfa(
                tenant,
                director,
                () -> service.approve(id, "Doanh nghiệp chỉ có hai người, đã đối chiếu chứng từ gốc"),
                EXCEPTION_PERMISSION));

        assertThat(stepUp)
                .isInstanceOf(org.springframework.security.core.AuthenticationException.class)
                .hasMessageContaining("Step-up");
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
        assertThat(exceptionCount(tenant, id)).isZero();

        // Cùng người, token đã qua MFA: duyệt được.
        as(
                tenant,
                director,
                () -> service.approve(id, "Doanh nghiệp chỉ có hai người, đã đối chiếu chứng từ gốc"),
                EXCEPTION_PERMISSION);
        assertThat(statusOf(tenant, id)).isEqualTo("APPROVED");
        assertThat(exceptionCount(tenant, id)).isEqualTo(1);
    }

    @Test
    void approvalWithoutConflictNeedsNoTwoFactorLogin() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();
        as(tenant, creator, () -> service.submit(id));

        // Có gửi kèm lý do mà không có xung đột: ngoại lệ không dùng tới nên không đòi MFA.
        asWithoutMfa(
                tenant,
                approver,
                () -> service.approve(id, "Không cần ngoại lệ nhưng vẫn gửi kèm lý do"),
                EXCEPTION_PERMISSION);

        assertThat(statusOf(tenant, id)).isEqualTo("APPROVED");
        assertThat(exceptionCount(tenant, id)).isZero();
    }

    /** Người không giữ quyền ngoại lệ nhận lỗi tách nhiệm như cũ, không biết quyền đó (hay nhánh đó) cần MFA. */
    @Test
    void whoLacksTheExceptionPermissionGetsTheSeparationErrorNotAStepUp() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID editor = UUID.randomUUID();
        enableException(tenant);
        UUID id = pendingEditedBy(tenant, creator, editor);

        Throwable thrown = catchThrowable(() -> asWithoutMfa(
                tenant, editor, () -> service.approve(id, "Cần duyệt gấp trong ngày hôm nay"), "tst.voucher:create"));

        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        business -> assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION));
        assertThat(exceptionCount(tenant, id)).isZero();
    }

    @Test
    void anApprovalWithoutConflictIgnoresTheReasonAndWritesNoException() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        enableException(tenant);
        UUID id = create(tenant, creator).requireId();
        as(tenant, creator, () -> service.submit(id));

        as(
                tenant,
                approver,
                () -> service.approve(id, "Không cần ngoại lệ nhưng vẫn gửi kèm lý do"),
                EXCEPTION_PERMISSION);

        assertThat(statusOf(tenant, id)).isEqualTo("APPROVED");
        assertThat(exceptionCount(tenant, id)).isZero();
    }

    @Test
    void reportIsPrivateToTheTenantAndNeedsItsPermission() {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();
        UUID director = UUID.randomUUID();
        enableException(tenantA);
        UUID id = pendingEditedBy(tenantA, UUID.randomUUID(), director);
        as(
                tenantA,
                director,
                () -> service.approve(id, "Doanh nghiệp chỉ có hai người, đã đối chiếu"),
                EXCEPTION_PERMISSION);

        var other = as(
                tenantB,
                UUID.randomUUID(),
                () -> report.page(null, null, null, null, PageRequest.of(0, 20)),
                "platform.separation-exception:read");
        Throwable denied = catchThrowable(() ->
                as(tenantA, UUID.randomUUID(), () -> report.page(null, null, null, null, PageRequest.of(0, 20))));

        assertThat(other.getTotalElements()).isZero();
        assertThat(denied).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    // ---- trợ giúp ----

    private SampleVoucher create(UUID tenant, UUID creator) {
        return as(
                tenant,
                creator,
                () -> service.create(
                        ORG_UNIT,
                        LocalDate.of(2026, 3, 15),
                        "SV" + UUID.randomUUID().toString().substring(0, 8),
                        new BigDecimal("5000")));
    }

    /** Chứng từ đã trình, người {@code editor} đã sửa một dòng lúc còn nháp (người lập là {@code creator}). */
    private UUID pendingEditedBy(UUID tenant, UUID creator, UUID editor) {
        SampleVoucher voucher = create(tenant, creator);
        UUID id = voucher.requireId();
        as(tenant, editor, () -> service.addLine(id, version(voucher), 1, BigDecimal.ONE, new BigDecimal("1000")));
        as(tenant, creator, () -> service.submit(id));
        return id;
    }

    private void enableException(UUID tenant) {
        as(
                tenant,
                UUID.randomUUID(),
                () -> settings.update(TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED, "true", null),
                "platform.tenant-setting:update");
    }

    private BusinessException refusedApproval(UUID tenant, UUID approver, UUID id) {
        return catchThrowableOfType(BusinessException.class, () -> as(tenant, approver, () -> service.approve(id)));
    }

    private BusinessException refusedException(
            UUID tenant, UUID approver, UUID id, String reason, String... permissions) {
        return catchThrowableOfType(
                BusinessException.class, () -> as(tenant, approver, () -> service.approve(id, reason), permissions));
    }

    /** SQLState khi chạy {@code sql} bằng {@code mep_owner} dưới {@code tenant}; {@code null} nếu không lỗi. Luôn rollback. */
    private static @Nullable String ownerSqlState(UUID tenant, String sql) {
        return MepPostgres.jdbcAs(MepPostgres.OWNER).execute((ConnectionCallback<@Nullable String>) connection -> {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement setTenant =
                        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (Statement statement = connection.createStatement()) {
                    statement.execute(sql);
                    return null;
                }
            } catch (SQLException e) {
                return e.getSQLState();
            } finally {
                connection.rollback();
            }
        });
    }

    private static long version(SampleVoucher voucher) {
        return java.util.Objects.requireNonNull(voucher.getVersion(), "version");
    }

    private long currentVersion(UUID tenant, UUID id) {
        return tx(
                tenant,
                () -> jdbc.sql("select version from tst.sample_voucher where id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single());
    }

    private String statusOf(UUID tenant, UUID id) {
        return tx(
                tenant,
                () -> jdbc.sql("select status from tst.sample_voucher where id = :id")
                        .param("id", id)
                        .query(String.class)
                        .single());
    }

    private List<String> eventActions(UUID tenant, UUID id, UUID actor) {
        return tx(
                tenant,
                () -> jdbc.sql("select action from plt.document_event"
                                + " where document_id = :id and actor_id = :actor order by seq")
                        .param("id", id)
                        .param("actor", actor)
                        .query(String.class)
                        .list());
    }

    private long exceptionCount(UUID tenant, UUID id) {
        return tx(
                tenant,
                () -> jdbc.sql("select count(*) from plt.separation_exception where document_id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single());
    }

    private <T> T tx(UUID tenant, Supplier<T> query) {
        return TenantContext.callAs(tenant, TenantContext.SYSTEM_USER_ID, () -> tx.execute(status -> query.get()));
    }

    private static void asRun(UUID tenant, UUID user, Runnable action) {
        as(tenant, user, () -> {
            action.run();
            return null;
        });
    }

    private static <T> T as(UUID tenant, UUID user, Supplier<T> action, String... permissions) {
        String[] granted = permissions.length == 0 ? new String[] {"tst.voucher:create"} : permissions;
        return run(tenant, user, action, TestPrincipals.user(tenant, user, granted));
    }

    /** Như {@link #as}, nhưng token của request chưa qua đăng nhập hai lớp (ADR 0023). */
    private static <T> T asWithoutMfa(UUID tenant, UUID user, Supplier<T> action, String... permissions) {
        return run(tenant, user, action, TestPrincipals.userWithoutMfa(tenant, user, permissions));
    }

    private static <T> T run(UUID tenant, UUID user, Supplier<T> action, MepAuthenticationToken principal) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(principal);
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
