package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.internal.document.DocumentIntegrityReport.DocumentIntegrityIssue;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherService;

/**
 * Job {@code document-integrity} (mục 12.2, ADR 0044): chứng từ đã ghi sổ bị sửa ngầm ở tầng database (role chủ bảng tắt
 * trigger trong một transaction) được phát hiện, ghi một dòng sự cố chỉ thêm, lần chạy đó {@code FAILED}; chạy lại không ghi
 * trùng và không thất bại lại; chứng từ không bị sửa không có sự cố; kế toán trưởng đọc được, người thiếu quyền thì không.
 * Gọi thẳng {@code run()} (lịch tắt trong test). Database dùng chung nên chỉ khẳng định trên tenant của test.
 */
@MepWorkerIntegrationTest
class DocumentIntegrityJobIT {

    private static final UUID APPROVER = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");
    private static final LocalDate DOC_DATE = LocalDate.of(2026, 3, 15);

    @Autowired
    DocumentIntegrityJob job;

    @Autowired
    DocumentIntegrityReport report;

    @Autowired
    SampleVoucherService service;

    @Autowired
    JdbcClient jdbc;

    @Test
    void silentlyChangedPostedDocumentIsReportedOnceAndUntouchedOnesAreNot() {
        UUID tenant = TenantFixtures.newTenant();
        UUID tampered = postedVoucher(tenant);
        UUID untouched = postedVoucher(tenant);
        String storedHash = contentHash(tenant, tampered);

        // mep_app không sửa được chứng từ đã ghi sổ (MEP02)...
        assertThat(SqlStates.of(catchThrowable(() -> asUser(
                        tenant,
                        USER_A,
                        () -> jdbc.sql("update tst.sample_voucher set code = 'X' where id = :id")
                                .param("id", tampered)
                                .update()))))
                .isEqualTo("MEP02");
        // ...nhưng role chủ bảng tắt được trigger: đó là kiểu sửa ngầm mà job phải bắt.
        changeCodeBypassingTriggers(tenant, tampered, "SUA-NGAM");

        Run first = runJob();

        assertThat(first.status()).isEqualTo("FAILED");
        assertThat(first.error()).contains("mã băm lệch");
        List<DocumentIntegrityIssue> issues = issuesOf(tenant);
        assertThat(issues).singleElement().satisfies(issue -> {
            assertThat(issue.documentType()).isEqualTo(SampleVoucher.DOCUMENT_TYPE);
            assertThat(issue.documentId()).isEqualTo(tampered);
            assertThat(issue.docNo()).isNotBlank();
            assertThat(issue.storedHash()).isEqualTo(storedHash);
            assertThat(issue.computedHash()).isNotEqualTo(storedHash).matches("[0-9a-f]{64}");
        });
        assertThat(issues).extracting(DocumentIntegrityIssue::documentId).doesNotContain(untouched);

        Run second = runJob();

        assertThat(issuesOf(tenant)).as("chạy lại không ghi trùng").hasSize(1);
        assertThat(second.status())
                .as("sự cố đã ghi không làm lần sau thất bại lại")
                .isEqualTo("SUCCEEDED");
    }

    @Test
    void issuesAreAppendOnlyAndNeedThePermission() {
        UUID tenant = TenantFixtures.newTenant();
        UUID tampered = postedVoucher(tenant);
        changeCodeBypassingTriggers(tenant, tampered, "SUA-NGAM-2");
        job.run();
        assertThat(issuesOf(tenant)).hasSize(1);

        // Dấu vết sự cố không xóa được.
        assertThat(SqlStates.of(catchThrowable(() -> asUser(
                        tenant,
                        USER_A,
                        () -> jdbc.sql("delete from plt.document_integrity_issue where document_id = :id")
                                .param("id", tampered)
                                .update()))))
                .as("mep_app không có quyền delete")
                .isEqualTo("42501");

        Throwable denied = catchThrowable(() -> asUser(tenant, USER_A, () -> report.page(null, PageRequest.of(0, 20))));
        assertThat(denied).isInstanceOf(AccessDeniedException.class);
        // Tenant khác không thấy sự cố của tenant này.
        assertThat(issuesOf(TenantFixtures.newTenant())).isEmpty();
    }

    // ---- dựng dữ liệu ----

    /** Chứng từ mẫu một dòng đã ghi sổ (mã băm đặt lúc ghi sổ). */
    private UUID postedVoucher(UUID tenant) {
        SampleVoucher voucher = asUser(
                tenant,
                USER_A,
                () -> service.create(
                        SampleVoucherService.ORG_UNIT,
                        DOC_DATE,
                        "SV" + UUID.randomUUID().toString().substring(0, 8),
                        new BigDecimal("5000")));
        UUID id = voucher.requireId();
        long version = voucher.getVersion();
        asUser(
                tenant,
                USER_A,
                () -> service.addLine(id, version, 1, new BigDecimal("2.5000"), new BigDecimal("1000.0000")));
        asUser(tenant, USER_A, () -> service.submit(id));
        asUser(tenant, APPROVER, () -> service.approve(id));
        asUser(tenant, APPROVER, () -> service.markPosted(id));
        return id;
    }

    /**
     * Sửa cột {@code code} của chứng từ đã ghi sổ bằng role chủ bảng: tắt trigger chặn, sửa rồi bật lại, trong <b>một</b>
     * transaction. {@code alter table} giữ khóa độc quyền tới lúc commit nên phiên khác không bao giờ thấy trigger tắt.
     */
    private static void changeCodeBypassingTriggers(UUID tenant, UUID id, String code) {
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement();
                    var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)");
                    var update = connection.prepareStatement("update tst.sample_voucher set code = ? where id = ?")) {
                setTenant.setString(1, tenant.toString());
                setTenant.execute();
                statement.execute("alter table tst.sample_voucher disable trigger user");
                update.setString(1, code);
                update.setObject(2, id);
                assertThat(update.executeUpdate()).isEqualTo(1);
                statement.execute("alter table tst.sample_voucher enable trigger user");
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
            return null;
        });
    }

    // ---- đọc lại ----

    private List<DocumentIntegrityIssue> issuesOf(UUID tenant) {
        UUID reader = UUID.randomUUID();
        return withPrincipal(
                TestPrincipals.user(tenant, reader, "platform.document-integrity:read"),
                () -> TenantContext.callAs(
                        tenant,
                        reader,
                        () -> report.page(null, PageRequest.of(0, 50)).getContent()));
    }

    private String contentHash(UUID tenant, UUID id) {
        return asUser(
                tenant,
                USER_A,
                () -> jdbc.sql("select content_hash from tst.sample_voucher where id = :id")
                        .param("id", id)
                        .query(String.class)
                        .single());
    }

    private record Run(UUID id, String status, String error) {}

    /**
     * Chạy job rồi đọc đúng dòng {@code plt.job_run} mà lần chạy này ghi. Không lấy "dòng mới nhất" theo
     * {@code started_at}: giờ đó đến từ {@code MutableClock}, và test khác trên cùng database (như {@code OpeningBalanceIT})
     * chạy job với đồng hồ đặt muộn hơn, nên dòng của nó đứng trên dòng của test này.
     */
    private Run runJob() {
        List<UUID> before = runIds();
        job.run();
        List<Run> added = jdbc
                .sql("select id, status, coalesce(error_message, '') as error from plt.job_run"
                        + " where job_name = 'document-integrity'")
                .query((rs, n) ->
                        new Run(rs.getObject("id", UUID.class), rs.getString("status"), rs.getString("error")))
                .list()
                .stream()
                .filter(run -> !before.contains(run.id()))
                .toList();
        assertThat(added).as("mỗi lần chạy ghi đúng một dòng job_run").hasSize(1);
        return added.get(0);
    }

    private List<UUID> runIds() {
        return jdbc.sql("select id from plt.job_run where job_name = 'document-integrity'")
                .query(UUID.class)
                .list();
    }

    // ---- ngữ cảnh chạy ----

    /**
     * Chạy dưới tenant và người dùng {@code user} có quyền gửi duyệt chứng từ mẫu ({@code tst.voucher:create}); các thao tác
     * trần của service mẫu (duyệt, ghi sổ, thêm dòng) không kiểm quyền. Đọc và ghi trần bằng {@code JdbcClient} cần
     * transaction: {@code TransactionTemplate} không dùng ở đây vì service mẫu tự mở transaction, còn câu SQL trần bọc
     * trong transaction của {@link #inTransaction}.
     */
    private <T> T asUser(UUID tenant, UUID user, Supplier<T> action) {
        return withPrincipal(
                TestPrincipals.user(tenant, user, "tst.voucher:create"),
                () -> TenantContext.callAs(tenant, user, () -> inTransaction(action)));
    }

    @Autowired
    org.springframework.transaction.support.TransactionTemplate tx;

    private <T> T inTransaction(Supplier<T> action) {
        return tx.execute(status -> action.get());
    }

    private static <T> T withPrincipal(MepAuthenticationToken token, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(token);
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
