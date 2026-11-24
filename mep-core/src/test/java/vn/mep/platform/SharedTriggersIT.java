package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.TenantFixtures.runAsTenant;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * Các hàm trigger dùng chung của {@code plt} (mục 12.2: không xóa cứng chứng từ đã duyệt, không sửa chứng từ đã ghi sổ,
 * không lùi trạng thái đã duyệt, không đụng dòng của chứng từ đã ghi sổ, bảng nhật ký chỉ thêm dòng) gắn vào
 * {@code tst.sample_document}, {@code tst.sample_document_line} và {@code tst.sample_log}. SQL viết tay trong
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

    /** Đã duyệt thì không lùi về nháp hay chờ duyệt (mục 12.2); trigger lùi trạng thái báo MEP04, không phải MEP02. */
    @ParameterizedTest
    @ValueSource(strings = {"DRAFT", "PENDING_APPROVAL"})
    void approvedCannotGoBackToDraftOrPending(String target) {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "APPROVED"));

        Throwable thrown = catchThrowable(() -> inTenantA(() -> updateStatus(id, target)));

        assertThat(thrown).isNotNull();
        assertThat(SqlStates.of(thrown)).isEqualTo("MEP04");
        assertThat(thrown.getMessage()).contains("tst.sample_document").contains(id.toString());
        assertThat(inTenantA(() -> statusOf(id))).isEqualTo("APPROVED");
    }

    @Test
    void approvedCanBecomePosted() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "APPROVED"));

        int posted = inTenantA(() -> updateStatus(id, "POSTED"));

        assertThat(posted).isEqualTo(1);
        assertThat(inTenantA(() -> statusOf(id))).isEqualTo("POSTED");
    }

    /** Đã duyệt vẫn sửa được nội dung khi giữ nguyên trạng thái: hàm chỉ chặn đổi trạng thái lùi, không chặn sửa. */
    @Test
    void approvedKeepingItsStatusCanStillBeEdited() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "APPROVED"));

        int updated = inTenantA(() -> updateAmount(id, 2000));

        assertThat(updated).isEqualTo(1);
        assertThat(inTenantA(() -> amountOf(id))).isEqualTo(2000L);
    }

    /** Chờ duyệt bị từ chối thì về nháp để sửa tiếp: chỉ từ APPROVED trở đi mới không lùi được. */
    @Test
    void pendingCanGoBackToDraft() {
        UUID id = UUID.randomUUID();
        inTenantA(() -> insertDocument(id, "PENDING_APPROVAL"));

        int updated = inTenantA(() -> updateStatus(id, "DRAFT"));

        assertThat(updated).isEqualTo(1);
        assertThat(inTenantA(() -> statusOf(id))).isEqualTo("DRAFT");
    }

    /**
     * Ở {@code tst.sample_document} trigger {@code forbid_change_when_posted} chạy trước (tên xếp trước) nên POSTED
     * về nháp ra MEP02; hàm lùi trạng thái phải tự chặn POSTED cả khi đứng một mình, nên thử trên bảng tạm không có
     * trigger kia.
     */
    @Test
    void postedCannotRegressEvenWithoutThePostedTrigger() throws SQLException {
        inOwnerTransaction(statement -> {
            statement.execute("create temp table regress_doc (id uuid primary key, status text not null)");
            statement.execute("create trigger regress_doc_forbid_regression before update on pg_temp.regress_doc"
                    + " for each row execute function plt.forbid_status_regression()");
            statement.execute("insert into pg_temp.regress_doc (id, status) values (gen_random_uuid(), 'POSTED')");

            // Lỗi làm hỏng transaction của PostgreSQL: lệnh thứ hai chỉ chạy được sau khi quay về savepoint.
            statement.execute("savepoint before_draft");
            Throwable toDraft =
                    catchThrowable(() -> statement.executeUpdate("update pg_temp.regress_doc set status = 'DRAFT'"));
            statement.execute("rollback to savepoint before_draft");
            Throwable toApproved =
                    catchThrowable(() -> statement.executeUpdate("update pg_temp.regress_doc set status = 'APPROVED'"));

            assertThat(toDraft).isNotNull();
            assertThat(SqlStates.of(toDraft)).isEqualTo("MEP04");
            assertThat(toApproved).isNotNull();
            assertThat(SqlStates.of(toApproved)).isEqualTo("MEP04");
        });
    }

    /**
     * Xóa trạng thái (đặt NULL) cũng là lùi: bảng quên {@code status not null} không được để người ta qua mặt bằng cách đặt
     * NULL (so sánh với NULL cho NULL nên điều kiện từng không chạy). Dòng cũ NULL thì đi đâu cũng được, để sửa dữ liệu hỏng.
     */
    @ParameterizedTest
    @ValueSource(strings = {"APPROVED", "POSTED"})
    void approvedOrPostedCannotBeClearedToNull(String from) throws SQLException {
        inOwnerTransaction(statement -> {
            statement.execute("create temp table null_regress_doc (id uuid primary key, status text)");
            statement.execute(
                    "create trigger null_regress_doc_forbid_regression before update on pg_temp.null_regress_doc"
                            + " for each row execute function plt.forbid_status_regression()");
            statement.execute(
                    "insert into pg_temp.null_regress_doc (id, status) values (gen_random_uuid(), '" + from + "')");

            Throwable thrown =
                    catchThrowable(() -> statement.executeUpdate("update pg_temp.null_regress_doc set status = null"));

            assertThat(thrown).isNotNull();
            assertThat(SqlStates.of(thrown)).isEqualTo("MEP04");
            assertThat(thrown.getMessage()).contains("NULL");
        });
    }

    @Test
    void rowWithNullStatusCanMoveToAnyStatus() throws SQLException {
        inOwnerTransaction(statement -> {
            statement.execute("create temp table null_regress_doc (id uuid primary key, status text)");
            statement.execute(
                    "create trigger null_regress_doc_forbid_regression before update on pg_temp.null_regress_doc"
                            + " for each row execute function plt.forbid_status_regression()");
            statement.execute("insert into pg_temp.null_regress_doc (id, status) values (gen_random_uuid(), null)");

            int updated = statement.executeUpdate("update pg_temp.null_regress_doc set status = 'POSTED'");

            assertThat(updated).isEqualTo(1);
        });
    }

    /**
     * Tham số sai của trigger bảng dòng phải làm hỏng ngay (22023) chứ không âm thầm không bảo vệ gì: số tham số sai, và tên
     * cột không có trong bảng dòng (tên bảng đầu sai đã tự báo lỗi qua regclass). Cột sai bị bắt ở cả ba lệnh, kể cả xóa (dòng
     * cũ) và thêm (dòng mới).
     */
    @Test
    void lineTriggerRejectsWrongArgumentsInsteadOfProtectingNothing() throws SQLException {
        inOwnerTransaction(statement -> {
            statement.execute("create temp table guard_line (id uuid primary key, document_id uuid)");
            statement.execute(
                    "insert into pg_temp.guard_line (id, document_id) values (gen_random_uuid(), gen_random_uuid())");
            statement.execute(
                    "create trigger guard_line_wrong_column before insert or update or delete on pg_temp.guard_line"
                            + " for each row execute function plt.forbid_line_change_when_header_posted('tst.sample_document', 'no_such_column')");

            for (String sql : new String[] {
                "insert into pg_temp.guard_line (id, document_id) values (gen_random_uuid(), gen_random_uuid())",
                "update pg_temp.guard_line set document_id = gen_random_uuid()",
                "delete from pg_temp.guard_line"
            }) {
                statement.execute("savepoint wrong_column");
                Throwable thrown = catchThrowable(() -> statement.execute(sql));
                statement.execute("rollback to savepoint wrong_column");

                assertThat(thrown).as(sql).isNotNull();
                assertThat(SqlStates.of(thrown)).as(sql).isEqualTo("22023");
                assertThat(thrown.getMessage())
                        .as(sql)
                        .contains("no_such_column")
                        .contains("guard_line");
            }

            statement.execute("drop trigger guard_line_wrong_column on pg_temp.guard_line");
            statement.execute(
                    "create trigger guard_line_one_argument before insert or update or delete on pg_temp.guard_line"
                            + " for each row execute function plt.forbid_line_change_when_header_posted('tst.sample_document')");
            Throwable oneArgument = catchThrowable(() -> statement.execute(
                    "insert into pg_temp.guard_line (id, document_id) values (gen_random_uuid(), gen_random_uuid())"));

            assertThat(oneArgument).isNotNull();
            assertThat(SqlStates.of(oneArgument)).isEqualTo("22023");
            assertThat(oneArgument.getMessage()).contains("hai tham số");
        });
    }

    /** Chứng từ đã ghi sổ thì dòng không thêm, không sửa, không xóa được (mục 12.2): ba lệnh đều MEP02. */
    @Test
    void linesOfAPostedDocumentCannotBeInsertedUpdatedOrDeleted() {
        UUID document = UUID.randomUUID();
        UUID line = UUID.randomUUID();
        inTenantA(() -> insertDocument(document, "DRAFT"));
        inTenantA(() -> insertLine(line, document, 1));
        inTenantA(() -> updateStatus(document, "POSTED"));

        Throwable inserted = catchThrowable(() -> inTenantA(() -> insertLine(UUID.randomUUID(), document, 2)));
        Throwable updated = catchThrowable(() -> inTenantA(() -> updateQuantity(line, 5)));
        Throwable deleted = catchThrowable(() -> inTenantA(() -> deleteLine(line)));

        assertThat(inserted).isNotNull();
        assertThat(SqlStates.of(inserted)).isEqualTo("MEP02");
        assertThat(inserted.getMessage()).contains("tst.sample_document_line").contains("tst.sample_document");
        assertThat(updated).isNotNull();
        assertThat(SqlStates.of(updated)).isEqualTo("MEP02");
        assertThat(deleted).isNotNull();
        assertThat(SqlStates.of(deleted)).isEqualTo("MEP02");
        assertThat(inTenantA(() -> countLinesOf(document))).isEqualTo(1);
        assertThat(inTenantA(() -> quantityOf(line))).isEqualTo(1L);
    }

    /** Dòng cũng không chuyển vào hoặc ra khỏi chứng từ đã ghi sổ bằng cách đổi cột trỏ về đầu: xét cả đầu cũ lẫn đầu mới. */
    @Test
    void lineCannotBeMovedIntoOrOutOfAPostedDocument() {
        UUID posted = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        UUID postedLine = UUID.randomUUID();
        UUID draftLine = UUID.randomUUID();
        inTenantA(() -> insertDocument(posted, "DRAFT"));
        inTenantA(() -> insertDocument(draft, "DRAFT"));
        inTenantA(() -> insertLine(postedLine, posted, 1));
        inTenantA(() -> insertLine(draftLine, draft, 1));
        inTenantA(() -> updateStatus(posted, "POSTED"));

        Throwable movedIn = catchThrowable(() -> inTenantA(() -> moveLine(draftLine, posted)));
        Throwable movedOut = catchThrowable(() -> inTenantA(() -> moveLine(postedLine, draft)));

        assertThat(movedIn).isNotNull();
        assertThat(SqlStates.of(movedIn)).isEqualTo("MEP02");
        assertThat(movedOut).isNotNull();
        assertThat(SqlStates.of(movedOut)).isEqualTo("MEP02");
        assertThat(inTenantA(() -> countLinesOf(posted))).isEqualTo(1);
        assertThat(inTenantA(() -> countLinesOf(draft))).isEqualTo(1);
    }

    /**
     * Chỉ ghi sổ mới khóa dòng: đã duyệt (chưa ghi sổ) thì dòng vẫn thêm, sửa, xóa bình thường, như chứng từ đang soạn.
     */
    @Test
    void linesOfAnApprovedDocumentCanStillChange() {
        UUID document = UUID.randomUUID();
        UUID line = UUID.randomUUID();
        inTenantA(() -> insertDocument(document, "APPROVED"));

        inTenantA(() -> insertLine(line, document, 1));
        int updated = inTenantA(() -> updateQuantity(line, 9));
        inTenantA(() -> insertLine(UUID.randomUUID(), document, 2));
        int deleted = inTenantA(() -> deleteLine(line));

        assertThat(updated).isEqualTo(1);
        assertThat(deleted).isEqualTo(1);
        assertThat(inTenantA(() -> countLinesOf(document))).isEqualTo(1);
    }

    /**
     * Khóa ngoại ghép {@code (tenant_id, document_id)} chặn dòng của tenant này trỏ vào đầu của tenant khác (kiểm
     * tham chiếu của PostgreSQL bỏ qua RLS nên khóa ngoại một cột không chặn được): vi phạm khóa ngoại 23503.
     */
    @Test
    void lineCannotPointAtADocumentOfAnotherTenant() throws SQLException {
        UUID tenantB = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        inOwnerTransaction(statement -> {
            statement.execute("select set_config('app.tenant_id', '" + tenantB + "', true)");
            statement.execute("insert into tst.sample_document"
                    + " (id, tenant_id, code, amount, status, version, created_at, created_by, updated_at, updated_by)"
                    + " values ('" + document + "', '" + tenantB + "', 'B-"
                    + document.toString().substring(0, 8)
                    + "', 1, 'DRAFT', 0, now(), '" + userB + "', now(), '" + userB + "')");
            // Dòng khai tenant A nhưng trỏ vào đầu của tenant B: with check của RLS đòi tenant A, khóa ngoại ghép đòi
            // cùng tenant.
            statement.execute("select set_config('app.tenant_id', '" + TENANT_A + "', true)");

            Throwable thrown = catchThrowable(() -> statement.execute("insert into tst.sample_document_line"
                    + " (id, tenant_id, document_id, line_no, quantity, version, created_at, created_by, updated_at, updated_by)"
                    + " values (gen_random_uuid(), '" + TENANT_A + "', '" + document + "', 1, 1, 0, now(), '" + userB
                    + "', now(), '" + userB + "')"));

            assertThat(thrown).isNotNull();
            assertThat(SqlStates.of(thrown)).isEqualTo("23503");
        });
    }

    /**
     * Khe hở đã đóng: dòng đổi trong lúc đầu đang được ghi sổ ở transaction khác không được lọt qua. Kết nối 1 ghi sổ đầu
     * (APPROVED sang POSTED) chưa commit; kết nối 2 sửa một dòng của đầu đó và phải bị chặn chờ (trigger lấy {@code for share}
     * trên dòng đầu, xung đột với update ghi sổ); kết nối 1 commit thì kết nối 2 đọc lại trạng thái đã commit và bị MEP02.
     * Không dùng giờ chờ cố định làm đồng bộ: chờ tới khi PostgreSQL báo kết nối 2 đang chờ khóa, có hạn chót.
     */
    @Test
    void lineChangeWaitsForConcurrentPostingAndIsRejected() throws Exception {
        UUID document = UUID.randomUUID();
        UUID line = UUID.randomUUID();
        inTenantA(() -> insertDocument(document, "APPROVED"));
        inTenantA(() -> insertLine(line, document, 1));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection posting = openAppTransaction();
                Connection lineChange = openAppTransaction();
                Connection monitor = openAppMonitor()) {
            try {
                executeUpdate(posting, "update tst.sample_document set status = 'POSTED' where id = ?", document);

                CompletableFuture<Integer> lineChangePid = new CompletableFuture<>();
                Future<Integer> blockedUpdate = executor.submit(() -> {
                    lineChangePid.complete(backendPid(lineChange));
                    return executeUpdate(
                            lineChange, "update tst.sample_document_line set quantity = 5 where id = ?", line);
                });
                awaitLockWait(monitor, lineChangePid.get(10, TimeUnit.SECONDS), blockedUpdate);
                assertThat(blockedUpdate.isDone())
                        .as("sửa dòng phải còn chờ ghi sổ đầu")
                        .isFalse();

                posting.commit();

                Throwable thrown = catchThrowable(() -> blockedUpdate.get(10, TimeUnit.SECONDS));
                assertThat(thrown).isInstanceOf(ExecutionException.class);
                assertThat(SqlStates.of(thrown)).isEqualTo("MEP02");
            } finally {
                posting.rollback();
                lineChange.rollback();
            }
        } finally {
            executor.shutdownNow();
        }
        assertThat(inTenantA(() -> statusOf(document))).isEqualTo("POSTED");
        assertThat(inTenantA(() -> quantityOf(line))).isEqualTo(1L);
    }

    /**
     * Chiều ngược lại của cùng khóa: ghi sổ đầu chờ thay đổi dòng đang dở. Kết nối 1 sửa dòng (giữ {@code for share} trên đầu)
     * chưa commit; kết nối 2 ghi sổ đầu và phải chờ; kết nối 1 commit thì việc ghi sổ chạy tiếp, dòng giữ thay đổi đã commit.
     */
    @Test
    void postingWaitsForInFlightLineChange() throws Exception {
        UUID document = UUID.randomUUID();
        UUID line = UUID.randomUUID();
        inTenantA(() -> insertDocument(document, "APPROVED"));
        inTenantA(() -> insertLine(line, document, 1));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection lineChange = openAppTransaction();
                Connection posting = openAppTransaction();
                Connection monitor = openAppMonitor()) {
            try {
                executeUpdate(lineChange, "update tst.sample_document_line set quantity = 5 where id = ?", line);

                CompletableFuture<Integer> postingPid = new CompletableFuture<>();
                Future<Integer> blockedPosting = executor.submit(() -> {
                    postingPid.complete(backendPid(posting));
                    return executeUpdate(
                            posting, "update tst.sample_document set status = 'POSTED' where id = ?", document);
                });
                awaitLockWait(monitor, postingPid.get(10, TimeUnit.SECONDS), blockedPosting);
                assertThat(blockedPosting.isDone())
                        .as("ghi sổ đầu phải còn chờ sửa dòng")
                        .isFalse();

                lineChange.commit();

                assertThat(blockedPosting.get(10, TimeUnit.SECONDS)).isEqualTo(1);
                posting.commit();
            } finally {
                lineChange.rollback();
                posting.rollback();
            }
        } finally {
            executor.shutdownNow();
        }
        assertThat(inTenantA(() -> statusOf(document))).isEqualTo("POSTED");
        assertThat(inTenantA(() -> quantityOf(line))).isEqualTo(5L);
    }

    /** {@code TRUNCATE} không đi qua trigger từng dòng nên bảng chỉ thêm cần trigger riêng; chủ bảng cũng bị chặn. */
    @Test
    void appendOnlyTableCannotBeTruncatedEvenByOwner() throws SQLException {
        inOwnerTransaction(statement -> {
            Throwable thrown = catchThrowable(() -> statement.execute("truncate table tst.sample_log"));

            assertThat(thrown).isNotNull();
            assertThat(SqlStates.of(thrown)).isEqualTo("MEP03");
            assertThat(thrown.getMessage()).contains("tst.sample_log");
        });
    }

    /**
     * Kết nối {@code mep_app} riêng, tắt autocommit, đã đặt tenant A và {@code lock_timeout} 10 giây cho transaction đang mở
     * (lỡ sai thì test lỗi chứ không treo).
     */
    private static Connection openAppTransaction() throws SQLException {
        Connection connection = DriverManager.getConnection(MepPostgres.jdbcUrl(), MepPostgres.APP, MepPostgres.APP);
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement(
                "select set_config('app.tenant_id', ?, true), set_config('lock_timeout', '10s', true)")) {
            statement.setString(1, TENANT_A.toString());
            statement.execute();
        }
        return connection;
    }

    /** Kết nối {@code mep_app} autocommit chỉ để xem {@code pg_stat_activity} của các kết nối cùng role. */
    private static Connection openAppMonitor() throws SQLException {
        return DriverManager.getConnection(MepPostgres.jdbcUrl(), MepPostgres.APP, MepPostgres.APP);
    }

    private static int executeUpdate(Connection connection, String sql, UUID id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            return statement.executeUpdate();
        }
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                var rs = statement.executeQuery("select pg_backend_pid()")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    /**
     * Chờ (hỏi lại, có hạn chót 10 giây) tới khi backend {@code pid} đang chờ một khóa theo {@code pg_stat_activity}. Nếu
     * việc đang chạy ở backend đó đã xong mà chưa từng chờ thì báo lỗi ngay: nghĩa là khóa không có tác dụng.
     */
    private static void awaitLockWait(Connection monitor, int pid, Future<?> work) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!isWaitingForLock(monitor, pid)) {
            assertThat(work.isDone())
                    .as("kết nối %d đã chạy xong mà không chờ khóa nào", pid)
                    .isFalse();
            assertThat(System.nanoTime())
                    .as("hết hạn chờ kết nối %d vào trạng thái chờ khóa", pid)
                    .isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    private static boolean isWaitingForLock(Connection monitor, int pid) throws SQLException {
        try (PreparedStatement statement = monitor.prepareStatement(
                "select count(*) from pg_stat_activity where pid = ? and wait_event_type = 'Lock'")) {
            statement.setInt(1, pid);
            try (var rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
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

    private void insertLine(UUID id, UUID document, int lineNo) {
        jdbc.sql("""
                        insert into tst.sample_document_line
                            (id, tenant_id, document_id, line_no, quantity, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenantId, :document, :lineNo, 1, 0, now(), :userId, now(), :userId)
                        """)
                .param("id", id)
                .param("tenantId", TENANT_A)
                .param("document", document)
                .param("lineNo", lineNo)
                .param("userId", USER_A)
                .update();
    }

    private int updateQuantity(UUID id, long quantity) {
        return jdbc.sql("update tst.sample_document_line set quantity = :quantity where id = :id")
                .param("id", id)
                .param("quantity", quantity)
                .update();
    }

    private int moveLine(UUID id, UUID document) {
        return jdbc.sql("update tst.sample_document_line set document_id = :document where id = :id")
                .param("id", id)
                .param("document", document)
                .update();
    }

    private int deleteLine(UUID id) {
        return jdbc.sql("delete from tst.sample_document_line where id = :id")
                .param("id", id)
                .update();
    }

    private long countLinesOf(UUID document) {
        return jdbc.sql("select count(*) from tst.sample_document_line where document_id = :document")
                .param("document", document)
                .query(Long.class)
                .single();
    }

    private long quantityOf(UUID id) {
        return jdbc.sql("select quantity from tst.sample_document_line where id = :id")
                .param("id", id)
                .query(Long.class)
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
