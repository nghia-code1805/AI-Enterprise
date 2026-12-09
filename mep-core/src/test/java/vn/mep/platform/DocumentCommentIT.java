package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.DocumentHistoryEntry.Action;
import vn.mep.platform.internal.setting.TenantSettingKey;
import vn.mep.platform.internal.setting.TenantSettingService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherService;

/**
 * Ý kiến của người trình, trả về và duyệt, cùng lịch sử đọc ra (mục 10.4, ADR 0026) trên PostgreSQL thật qua
 * {@link SampleVoucher}: ý kiến ghi cùng dòng hành động, cắt khoảng trắng, trống là không có, tối đa 500 ký tự (đếm theo ký
 * tự), bắt buộc khi trả về nháp (thiếu thì không ghi gì và chứng từ không đổi); dấu ngoại lệ tách nhiệm là cột riêng nên người
 * dùng không giả được (kể cả khi gõ đúng chuỗi dấu cũ {@code SEPARATION_EXCEPTION}); lịch sử không rò sang tenant khác.
 */
@MepIntegrationTest
class DocumentCommentIT {

    private static final UUID ORG_UNIT = SampleVoucherService.ORG_UNIT;
    private static final String EXCEPTION_PERMISSION = "platform.separation-exception:approve";

    @Autowired
    SampleVoucherService service;

    @Autowired
    TenantSettingService settings;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Test
    void everyDecisionKeepsItsCommentInOrder() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID returner = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();

        as(tenant, creator, () -> service.submit(id, "Nhờ duyệt trước thứ Sáu"));
        as(tenant, returner, () -> service.returnToDraft(id, "Sai số tiền, kiểm lại hợp đồng"));
        as(tenant, creator, () -> service.submit(id, null));
        as(tenant, approver, () -> service.approve(id, "Đã đối chiếu hợp đồng số 12", null));

        List<DocumentHistoryEntry> history = as(tenant, approver, () -> service.historyOf(id));

        assertThat(history)
                .extracting(DocumentHistoryEntry::action)
                .containsExactly(Action.SUBMIT, Action.RETURN, Action.SUBMIT, Action.APPROVE);
        assertThat(history)
                .extracting(DocumentHistoryEntry::comment)
                .containsExactly(
                        "Nhờ duyệt trước thứ Sáu",
                        "Sai số tiền, kiểm lại hợp đồng",
                        null,
                        "Đã đối chiếu hợp đồng số 12");
        assertThat(history)
                .extracting(DocumentHistoryEntry::actorId)
                .containsExactly(creator, returner, creator, approver);
        assertThat(history).extracting(DocumentHistoryEntry::levelNo).containsExactly(null, null, null, 1);
        assertThat(history)
                .extracting(DocumentHistoryEntry::separationException)
                .containsOnly(false);
        assertThat(history.get(3).occurredAt()).isAfterOrEqualTo(history.get(0).occurredAt());
    }

    @Test
    void commentIsTrimmedAndBlankIsStoredAsNull() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();

        as(tenant, creator, () -> service.submit(id, "   "));
        as(tenant, UUID.randomUUID(), () -> service.returnToDraft(id, "  Thiếu chữ ký  "));

        assertThat(rawComments(tenant, id)).containsExactly(null, "Thiếu chữ ký");
    }

    @Test
    void returningWithoutACommentIsRefusedAndWritesNothing() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();
        as(tenant, creator, () -> service.submit(id));

        for (String missing : new String[] {null, "", "  \n "}) {
            BusinessException refused = catchThrowableOfType(
                    BusinessException.class,
                    () -> as(tenant, UUID.randomUUID(), () -> service.returnToDraft(id, missing)));
            assertThat(refused.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
            assertThat(refused.violations())
                    .extracting(violation -> violation.field())
                    .containsExactly("comment");
        }

        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
        assertThat(rawActions(tenant, id)).containsExactly("SUBMIT");
    }

    @Test
    void commentLimitIsFiveHundredCharacters() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();
        String limit = "ế".repeat(DocumentLifecycle.MAX_COMMENT_LENGTH);

        as(tenant, creator, () -> service.submit(id, limit));
        assertThat(rawComments(tenant, id)).containsExactly(limit);

        BusinessException refused = catchThrowableOfType(
                BusinessException.class,
                () -> as(tenant, UUID.randomUUID(), () -> service.returnToDraft(id, limit + "x")));
        assertThat(refused.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
        assertThat(statusOf(tenant, id)).isEqualTo("PENDING_APPROVAL");
        assertThat(rawActions(tenant, id)).containsExactly("SUBMIT");
    }

    @Test
    void commentLimitCountsCharactersNotUtf16Units() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();
        // 500 ký tự ngoài mặt phẳng cơ bản: 1000 đơn vị UTF-16 nhưng đúng 500 ký tự, nên vừa đủ cột varchar(500).
        String emoji = Character.toString(0x1F600).repeat(DocumentLifecycle.MAX_COMMENT_LENGTH);

        as(tenant, creator, () -> service.submit(id, emoji));

        assertThat(rawComments(tenant, id)).containsExactly(emoji);
    }

    @Test
    void refusedApprovalDoesNotKeepItsComment() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();
        as(tenant, creator, () -> service.submit(id));

        // Người lập không tự duyệt được: lần duyệt bị từ chối nên ý kiến đi kèm không được ghi.
        Throwable refused =
                catchThrowable(() -> as(tenant, creator, () -> service.approve(id, "Tự duyệt cho nhanh", null)));

        assertThat(refused).isInstanceOf(BusinessException.class);
        assertThat(rawActions(tenant, id)).containsExactly("SUBMIT");
    }

    @Test
    void exceptionApprovalKeepsTheUsersCommentAndFlagsTheRowSeparately() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        as(
                tenant,
                UUID.randomUUID(),
                () -> settings.update(TenantSettingKey.SEPARATION_DIRECTOR_EXCEPTION_ENABLED, "true", null),
                "platform.tenant-setting:update");
        SampleVoucher voucher = create(tenant, creator);
        UUID id = voucher.requireId();
        long version = java.util.Objects.requireNonNull(voucher.getVersion());
        as(tenant, director, () -> service.addLine(id, version, 1, BigDecimal.ONE, new BigDecimal("1000")));
        as(tenant, creator, () -> service.submit(id));

        DocumentStatus status = as(
                tenant,
                director,
                () -> service.approve(id, "Đã xem chứng từ gốc", "Doanh nghiệp chỉ có hai người, Giám đốc tự kiểm"),
                EXCEPTION_PERMISSION);

        assertThat(status).isEqualTo(DocumentStatus.APPROVED);
        DocumentHistoryEntry approve = as(tenant, director, () -> service.historyOf(id)).stream()
                .filter(entry -> entry.action() == Action.APPROVE)
                .findFirst()
                .orElseThrow();
        assertThat(approve.comment()).isEqualTo("Đã xem chứng từ gốc");
        assertThat(approve.separationException()).isTrue();
        // Lý do ngoại lệ là việc của báo cáo hậu kiểm, không lẫn vào ý kiến hiển thị ở lịch sử.
        assertThat(approve.comment()).doesNotContain("Doanh nghiệp chỉ có hai người");
    }

    @Test
    void typingTheOldMarkerAsACommentDoesNotForgeAnException() {
        UUID tenant = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        UUID id = create(tenant, creator).requireId();

        as(tenant, creator, () -> service.submit(id, "SEPARATION_EXCEPTION"));
        as(tenant, approver, () -> service.approve(id, "SEPARATION_EXCEPTION", null));

        List<DocumentHistoryEntry> history = as(tenant, approver, () -> service.historyOf(id));

        // Chuỗi đó chỉ là ý kiến: cờ ngoại lệ do khung đặt, người dùng không đặt được.
        assertThat(history)
                .extracting(DocumentHistoryEntry::comment)
                .containsExactly("SEPARATION_EXCEPTION", "SEPARATION_EXCEPTION");
        assertThat(history)
                .extracting(DocumentHistoryEntry::separationException)
                .containsOnly(false);
    }

    @Test
    void databaseRefusesAnExceptionFlagOnAnythingButApprove() {
        UUID tenant = TenantFixtures.newTenant();
        UUID id = create(tenant, UUID.randomUUID()).requireId();

        Throwable thrown = catchThrowable(() -> insertEvent(tenant, id, "SUBMIT", null, null, true));

        assertThat(SqlStates.of(thrown)).isEqualTo("23514");
    }

    @Test
    void historyOfOneTenantIsInvisibleToAnother() {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();
        UUID creator = UUID.randomUUID();
        UUID id = create(tenantA, creator).requireId();
        as(tenantA, creator, () -> service.submit(id, "Chỉ tenant A được thấy ý kiến này"));

        long seenByB = tx(
                tenantB,
                () -> jdbc.sql("select count(*) from plt.document_event where document_id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single());
        BusinessException notFound = catchThrowableOfType(
                BusinessException.class, () -> as(tenantB, UUID.randomUUID(), () -> service.historyOf(id)));

        assertThat(seenByB).isZero();
        assertThat(notFound.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND);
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

    private void insertEvent(
            UUID tenant, UUID id, String action, @Nullable Integer level, @Nullable String comment, boolean exception) {
        tx(
                tenant,
                () -> jdbc.sql("""
                                insert into plt.document_event (id, tenant_id, document_type, document_id, action, level_no,
                                    actor_id, occurred_at, comment, separation_exception)
                                values (:id, :tenant, 'SAMPLE_VOUCHER', :document, :action, :level, :actor, :now, :comment,
                                    :exception)
                                """)
                        .param("id", Ids.newId())
                        .param("tenant", tenant)
                        .param("document", id)
                        .param("action", action)
                        .param("level", level)
                        .param("actor", UUID.randomUUID())
                        .param("now", Timestamp.valueOf("2026-12-10 08:00:00"))
                        .param("comment", comment)
                        .param("exception", exception)
                        .update());
    }

    private List<@Nullable String> rawComments(UUID tenant, UUID id) {
        return tx(
                tenant,
                () -> jdbc.sql("select comment from plt.document_event where document_id = :id order by seq")
                        .param("id", id)
                        .query((rs, n) -> rs.getString("comment"))
                        .list());
    }

    private List<String> rawActions(UUID tenant, UUID id) {
        return tx(
                tenant,
                () -> jdbc.sql("select action from plt.document_event where document_id = :id order by seq")
                        .param("id", id)
                        .query(String.class)
                        .list());
    }

    private String statusOf(UUID tenant, UUID id) {
        return tx(
                tenant,
                () -> jdbc.sql("select status from tst.sample_voucher where id = :id")
                        .param("id", id)
                        .query(String.class)
                        .single());
    }

    private <T> T tx(UUID tenant, Supplier<T> query) {
        return TenantContext.callAs(tenant, TenantContext.SYSTEM_USER_ID, () -> tx.execute(status -> query.get()));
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
