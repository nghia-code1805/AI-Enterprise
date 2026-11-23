package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.TenantFixtures.runAsTenant;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;

/**
 * Ba hàm trigger dùng chung của {@code plt} (mục 12.2: không xóa cứng chứng từ đã duyệt, không sửa chứng từ đã ghi sổ,
 * bảng nhật ký chỉ thêm dòng) gắn vào {@code tst.sample_document} và {@code tst.sample_log}. SQL viết tay trong
 * transaction của tenant A để chứng minh lớp chặn nằm ở database, không ở code ứng dụng. Mọi test dùng chung một
 * database nên mỗi test tự sinh id riêng.
 */
@MepIntegrationTest
class SharedTriggersIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void draftDocumentCanBeDeleted() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "DRAFT"));

        int deleted = inTenantA(() -> deleteDocument(id));

        assertThat(deleted).isEqualTo(1);
        assertThat(inTenantA(() -> countDocuments(id))).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING_APPROVAL", "APPROVED", "POSTED"})
    void deletingNonDraftDocumentIsRejected(String status) {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, status));

        Throwable thrown = catchThrowable(() -> inTenantA(() -> deleteDocument(id)));

        assertThat(thrown).isNotNull();
        assertThat(SqlStates.of(thrown)).isEqualTo("MEP01");
        assertThat(thrown.getMessage()).contains("chứng từ đảo").contains("tst.sample_document");
        assertThat(inTenantA(() -> countDocuments(id))).isEqualTo(1);
    }

    @Test
    void postedDocumentCannotBeUpdated() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "POSTED"));

        Throwable thrown = catchThrowable(() -> inTenantA(() -> updateAmount(id, 2000)));

        assertThat(thrown).isNotNull();
        assertThat(SqlStates.of(thrown)).isEqualTo("MEP02");
        assertThat(thrown.getMessage()).contains("chứng từ đảo").contains("tst.sample_document");
        assertThat(inTenantA(() -> amountOf(id))).isEqualTo(1000L);
    }

    @Test
    void approvedDocumentCanBeMovedToPosted() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "APPROVED"));

        int updated = inTenantA(() -> updateStatus(id, "POSTED"));

        assertThat(updated).isEqualTo(1);
        assertThat(inTenantA(() -> statusOf(id))).isEqualTo("POSTED");
    }

    @Test
    void postedDocumentCannotBeMovedBackToDraft() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "POSTED"));

        Throwable thrown = catchThrowable(() -> inTenantA(() -> updateStatus(id, "DRAFT")));

        assertThat(thrown).isNotNull();
        assertThat(SqlStates.of(thrown)).isEqualTo("MEP02");
        assertThat(inTenantA(() -> statusOf(id))).isEqualTo("POSTED");
    }

    /**
     * Bảng dùng hàm trigger mà quên {@code status not null} thì dòng {@code status} NULL không được lọt qua: so sánh
     * {@code <>} với NULL cho NULL nên nhánh chặn từng không chạy và dòng bị xóa êm. Bảng tạm của kết nối
     * {@code mep_owner}, rollback cuối test.
     */
    @Test
    void deletingRowWithNullStatusIsRejected() throws SQLException {
        inOwnerTransaction(statement -> {
            createNullableStatusTable(statement);
            statement.execute("insert into pg_temp.null_status_doc (id, status) values (gen_random_uuid(), null)");

            Throwable thrown = catchThrowable(() -> statement.executeUpdate("delete from pg_temp.null_status_doc"));

            assertThat(thrown).isNotNull();
            assertThat(SqlStates.of(thrown)).isEqualTo("MEP01");
            assertThat(thrown.getMessage()).contains("chỉ chứng từ nháp mới được xóa");
        });
    }

    /** {@code status} NULL không phải POSTED nên dòng sửa được (để sửa lại dữ liệu hỏng), còn xóa thì bị chặn. */
    @Test
    void rowWithNullStatusIsNotPostedSoItCanBeUpdated() throws SQLException {
        inOwnerTransaction(statement -> {
            createNullableStatusTable(statement);
            statement.execute("insert into pg_temp.null_status_doc (id, status) values (gen_random_uuid(), null)");

            int updated = statement.executeUpdate("update pg_temp.null_status_doc set status = 'DRAFT'");

            assertThat(updated).isEqualTo(1);
        });
    }

    @Test
    void appendOnlyTableAcceptsInsertButRejectsUpdateAndDelete() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertLog(id, "mở sổ"));
        assertThat(inTenantA(() -> countLogs(id))).isEqualTo(1);

        Throwable updateThrown = catchThrowable(() -> inTenantA(() -> updateLog(id, "sửa lại")));
        Throwable deleteThrown = catchThrowable(() -> inTenantA(() -> deleteLog(id)));

        assertThat(updateThrown).isNotNull();
        assertThat(SqlStates.of(updateThrown)).isEqualTo("MEP03");
        assertThat(updateThrown.getMessage()).contains("tst.sample_log");
        assertThat(deleteThrown).isNotNull();
        assertThat(SqlStates.of(deleteThrown)).isEqualTo("MEP03");
        assertThat(deleteThrown.getMessage()).contains("tst.sample_log");
        assertThat(inTenantA(() -> countLogs(id))).isEqualTo(1);
        assertThat(inTenantA(() -> messageOf(id))).isEqualTo("mở sổ");
    }

    /** Việc chạy trên một {@link Statement} của kết nối {@code mep_owner}; được phép ném {@link SQLException}. */
    @FunctionalInterface
    private interface OwnerWork {
        void run(Statement statement) throws SQLException;
    }

    /** Chạy {@code work} trên kết nối {@code mep_owner} riêng, tắt autocommit, rồi rollback: không để lại gì trong database dùng chung. */
    private static void inOwnerTransaction(OwnerWork work) throws SQLException {
        try (Connection connection =
                DriverManager.getConnection(MepPostgres.jdbcUrl(), MepPostgres.OWNER, MepPostgres.OWNER)) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                work.run(statement);
            } finally {
                connection.rollback();
            }
        }
    }

    /** Bảng tạm có {@code status} cho phép NULL (cố ý vi phạm quy ước), gắn hai trigger xóa và sửa dùng chung. */
    private static void createNullableStatusTable(Statement statement) throws SQLException {
        statement.execute("create temp table null_status_doc (id uuid primary key, status text)");
        statement.execute("create trigger null_status_doc_forbid_delete before delete on pg_temp.null_status_doc"
                + " for each row execute function plt.forbid_delete_unless_draft()");
        statement.execute("create trigger null_status_doc_forbid_change before update on pg_temp.null_status_doc"
                + " for each row execute function plt.forbid_change_when_posted()");
    }

    /** Chạy {@code action} trong một transaction dưới tenant A và trả kết quả; lỗi từ database được ném ra nguyên vẹn. */
    private <T> T inTenantA(Supplier<T> action) {
        return asTenant(TENANT_A, () -> tx.execute(status -> action.get()));
    }

    /** Như {@link #inTenantA(Supplier)} cho đoạn code không trả giá trị. */
    private void inTenantA(Runnable action) {
        runAsTenant(TENANT_A, () -> tx.executeWithoutResult(status -> action.run()));
    }

    private void insertDocument(UUID id, String status) {
        jdbc.sql("""
                        insert into tst.sample_document
                            (id, tenant_id, code, amount, status, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenantId, :code, 1000, :status, 0, now(), :userId, now(), :userId)
                        """)
                .param("id", id)
                .param("tenantId", TENANT_A)
                .param("code", "TR-" + id.toString().substring(0, 8))
                .param("status", status)
                .param("userId", USER_A)
                .update();
    }

    private int deleteDocument(UUID id) {
        return jdbc.sql("delete from tst.sample_document where id = :id")
                .param("id", id)
                .update();
    }

    private int updateAmount(UUID id, long amount) {
        return jdbc.sql("update tst.sample_document set amount = :amount where id = :id")
                .param("id", id)
                .param("amount", amount)
                .update();
    }

    private int updateStatus(UUID id, String status) {
        return jdbc.sql("update tst.sample_document set status = :status where id = :id")
                .param("id", id)
                .param("status", status)
                .update();
    }

    private long countDocuments(UUID id) {
        return jdbc.sql("select count(*) from tst.sample_document where id = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    private long amountOf(UUID id) {
        return jdbc.sql("select amount from tst.sample_document where id = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    private String statusOf(UUID id) {
        return jdbc.sql("select status from tst.sample_document where id = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }

    private void insertLog(UUID id, String message) {
        jdbc.sql(
                        "insert into tst.sample_log (id, tenant_id, message, created_at) values (:id, :tenantId, :message, now())")
                .param("id", id)
                .param("tenantId", TENANT_A)
                .param("message", message)
                .update();
    }

    private int updateLog(UUID id, String message) {
        return jdbc.sql("update tst.sample_log set message = :message where id = :id")
                .param("id", id)
                .param("message", message)
                .update();
    }

    private int deleteLog(UUID id) {
        return jdbc.sql("delete from tst.sample_log where id = :id")
                .param("id", id)
                .update();
    }

    private long countLogs(UUID id) {
        return jdbc.sql("select count(*) from tst.sample_log where id = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    private String messageOf(UUID id) {
        return jdbc.sql("select message from tst.sample_log where id = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }
}
