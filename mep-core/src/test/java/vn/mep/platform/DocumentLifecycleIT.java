package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.Concurrency.Outcome;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherController;
import vn.mep.testsupport.sample.SampleVoucherRepository;
import vn.mep.testsupport.sample.SampleVoucherService;

/**
 * Khung chứng từ (mục 12.2, ADR 0017) trên PostgreSQL thật qua {@link SampleVoucher}: vòng đời Nháp → Chờ duyệt → Đã duyệt
 * → Đã ghi sổ, số chứng từ và hạn lưu trữ chỉ có từ lúc duyệt, người lập không tự duyệt, mã băm lúc ghi sổ, chặn sửa ở cả
 * tầng ứng dụng lẫn trigger của database, sửa dòng con tăng {@code version} của gốc, và lỗi của trigger ra HTTP đúng mã.
 * <p>
 * Dùng context mặc định của {@link MepIntegrationTest} (bộ cấp số, service và controller mẫu đã nằm trong
 * {@code MepTestDatabaseConfiguration}). Mọi IT dùng chung một database nên mỗi test dùng tenant ngẫu nhiên của riêng nó và
 * không khẳng định số dòng toàn bảng.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class DocumentLifecycleIT {

    private static final UUID CREATOR = USER_A;
    private static final UUID ORG_UNIT = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");
    private static final LocalDate DOC_DATE = LocalDate.of(2026, 3, 15);
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    SampleVoucherService service;

    @Autowired
    SampleVoucherRepository vouchers;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformJson json;

    @Autowired
    MockMvc mvc;

    // ---- vòng đời ----

    @Test
    void lifecycleOutsideTransactionIsRejected() {
        UUID tenant = UUID.randomUUID();
        SampleVoucher voucher = createVoucher(tenant);

        // MANDATORY: cả bốn thao tác đòi một transaction đang chạy, không tự mở transaction riêng.
        List<Supplier<DocumentStatus>> operations = List.of(
                () -> lifecycle.submit(voucher),
                () -> lifecycle.approve(voucher),
                () -> lifecycle.returnToDraft(voucher),
                () -> lifecycle.markPosted(voucher));
        for (Supplier<DocumentStatus> operation : operations) {
            Throwable thrown = catchThrowable(() -> as(tenant, APPROVER_ONE, operation));
            assertThat(thrown).isInstanceOf(IllegalTransactionStateException.class);
        }
        assertThat(rowOf(tenant, voucher.requireId()).status()).isEqualTo("DRAFT");
    }

    @Test
    void approvedVoucherHasNumberAndRetentionInDatabase() {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();

        // Nháp và chờ duyệt chưa có số, chưa có hạn lưu.
        assertThat(rowOf(tenant, id)).satisfies(row -> {
            assertThat(row.status()).isEqualTo("DRAFT");
            assertThat(row.docNo()).isNull();
            assertThat(row.retentionUntil()).isNull();
            assertThat(row.retentionClass()).isEqualTo("R10");
        });
        assertThat(as(tenant, CREATOR, () -> service.submit(id))).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(rowOf(tenant, id)).satisfies(row -> {
            assertThat(row.status()).isEqualTo("PENDING_APPROVAL");
            assertThat(row.docNo()).isNull();
            assertThat(row.retentionUntil()).isNull();
        });

        assertThat(as(tenant, APPROVER_ONE, () -> service.approve(id))).isEqualTo(DocumentStatus.APPROVED);

        assertThat(rowOf(tenant, id)).satisfies(row -> {
            assertThat(row.status()).isEqualTo("APPROVED");
            assertThat(row.docNo()).matches("SV-2026-\\d{6}");
            // Hạn lưu = 31/12 của (năm của ngày chứng từ + 10), không phải ngày duyệt.
            assertThat(row.retentionUntil()).isEqualTo(LocalDate.of(2036, 12, 31));
            assertThat(row.contentHash()).isNull();
        });
    }

    @Test
    void approverIsCheckedAgainstTheCreatorNotTheTenant() {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();
        as(tenant, CREATOR, () -> service.submit(id));

        Throwable thrown = catchThrowable(() -> as(tenant, CREATOR, () -> service.approve(id)));

        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        business -> assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.SELF_APPROVAL));
        // Giao dịch đã rollback: vẫn chờ duyệt, chưa có số.
        assertThat(rowOf(tenant, id)).satisfies(row -> {
            assertThat(row.status()).isEqualTo("PENDING_APPROVAL");
            assertThat(row.docNo()).isNull();
        });
        // Người khác duyệt được ngay sau đó.
        assertThat(as(tenant, APPROVER_ONE, () -> service.approve(id))).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void postedVoucherCarriesContentHashOfItsContentIncludingLines() throws NoSuchAlgorithmException {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();
        addLine(tenant, id, 1, "2.5000", "1000.0000");
        addLine(tenant, id, 2, "1.0000", "250.0000");
        as(tenant, CREATOR, () -> service.submit(id));
        as(tenant, APPROVER_ONE, () -> service.approve(id));

        assertThat(as(tenant, APPROVER_ONE, () -> service.markPosted(id))).isEqualTo(DocumentStatus.POSTED);

        VoucherRow row = rowOf(tenant, id);
        assertThat(row.status()).isEqualTo("POSTED");
        assertThat(row.contentHash()).matches("[0-9a-f]{64}");
        // Tính lại độc lập: SHA-256 của JSON chuẩn tắc của nội dung (đầu + dòng) tại thời điểm ghi sổ.
        Object content = as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> {
                    SampleVoucher loaded = vouchers.findById(id).orElseThrow();
                    return loaded.contentForHash();
                }));
        String canonical = json.write(content);
        assertThat(canonical).contains("\"quantity\":\"2.5000\"").contains("\"docNo\":\"" + row.docNo() + "\"");
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        assertThat(row.contentHash()).isEqualTo(HexFormat.of().formatHex(digest));
    }

    @Test
    void pendingVoucherCanReturnToDraftAndBeEditedAgain() {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();
        as(tenant, CREATOR, () -> service.submit(id));

        assertThat(as(tenant, APPROVER_ONE, () -> service.returnToDraft(id))).isEqualTo(DocumentStatus.DRAFT);

        long version = rowOf(tenant, id).version();
        as(tenant, CREATOR, () -> service.addLine(id, version, 1, new BigDecimal("1"), new BigDecimal("10")));
        assertThat(lineCount(tenant, id)).isEqualTo(1);
    }

    // ---- chặn sửa, xóa ----

    @Test
    void editingAnApprovedVoucherIsInvalidState() {
        UUID tenant = UUID.randomUUID();
        UUID id = approvedVoucher(tenant);
        long version = rowOf(tenant, id).version();

        // Tầng thực thể: sửa đầu chứng từ khi không còn là nháp.
        Throwable renamed = catchThrowable(() -> as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> {
                    vouchers.findById(id).orElseThrow().rename("SUA-SAU-DUYET");
                    return null;
                })));
        // Tầng service: sửa dòng con (đi qua khóa tăng version của gốc rồi mới bị từ chối).
        Throwable lineEdited = catchThrowable(() -> as(
                tenant,
                CREATOR,
                () -> service.editLine(id, version, 1, new BigDecimal("9.0000"), new BigDecimal("9.0000"))));

        for (Throwable thrown : List.of(renamed, lineEdited)) {
            assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, business -> {
                assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.DOCUMENT_INVALID_STATE);
                assertThat(business.errorCode().httpStatus()).isEqualTo(409);
            });
        }
        VoucherRow after = rowOf(tenant, id);
        assertThat(after.status()).isEqualTo("APPROVED");
        assertThat(after.code()).doesNotContain("SUA-SAU-DUYET");
        // Giao dịch bị từ chối đã rollback cả lần tăng version của khóa nạp dòng con.
        assertThat(after.version()).isEqualTo(version);
        assertThat(lineQuantity(tenant, id, 1)).isEqualByComparingTo("2.5000");
    }

    @Test
    void databaseTriggersGuardEvenWhenTheApplicationIsBypassed() {
        UUID tenant = UUID.randomUUID();
        UUID approved = approvedVoucher(tenant);
        UUID posted = approvedVoucher(tenant);
        as(tenant, APPROVER_ONE, () -> service.markPosted(posted));

        // MEP01: xóa chứng từ không phải nháp.
        assertThat(sqlStateOf(tenant, "delete from tst.sample_voucher where id = :id", approved))
                .isEqualTo("MEP01");
        // MEP04: lùi trạng thái đã duyệt về nháp.
        assertThat(sqlStateOf(tenant, "update tst.sample_voucher set status = 'DRAFT' where id = :id", approved))
                .isEqualTo("MEP04");
        // MEP02: sửa đầu chứng từ đã ghi sổ, sửa và xóa dòng của nó.
        assertThat(sqlStateOf(tenant, "update tst.sample_voucher set code = 'X' where id = :id", posted))
                .isEqualTo("MEP02");
        assertThat(sqlStateOf(
                        tenant,
                        "update tst.sample_voucher_line set unit_price = 1 where sample_voucher_id = :id",
                        posted))
                .isEqualTo("MEP02");
        assertThat(sqlStateOf(tenant, "delete from tst.sample_voucher_line where sample_voucher_id = :id", posted))
                .isEqualTo("MEP02");
        assertThat(rowOf(tenant, approved).status()).isEqualTo("APPROVED");
        assertThat(rowOf(tenant, posted).status()).isEqualTo("POSTED");
    }

    @Test
    void deletingAnApprovedVoucherSurfacesAsDocumentInvalidState() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID id = approvedVoucher(tenant);
        VoucherRow before = rowOf(tenant, id);

        mvc.perform(delete(SampleVoucherController.BASE_PATH + "/" + id)
                        .header("If-Match", "\"" + before.version() + "\"")
                        .with(authentication(tokenOf(tenant, CREATOR))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"))
                .andExpect(jsonPath("$.title").value(DocumentErrorCode.DOCUMENT_INVALID_STATE.title()))
                // Đúng câu cố định của ánh xạ MEP01 (không phải thông điệp của requireDraft): bằng chứng lỗi đi qua
                // trigger.
                .andExpect(jsonPath("$.detail").value(ApiProblems.DOCUMENT_GUARD_DETAIL))
                .andExpect(jsonPath("$.traceId").value(matchesPattern("^[0-9a-f]{32}$")))
                .andExpect(jsonPath("$.errors").isEmpty())
                // Thân lỗi không lộ tên bảng, id dòng hay mã lỗi của trigger (`instance` là đường dẫn client đã gửi nên
                // có id, chỉ kiểm `detail`).
                .andExpect(content().string(not(containsString("sample_voucher"))))
                .andExpect(content().string(not(containsString("tst."))))
                .andExpect(content().string(not(containsString("MEP01"))))
                .andExpect(jsonPath("$.detail").value(not(containsString(id.toString()))));

        assertThat(rowOf(tenant, id).status()).isEqualTo("APPROVED");
    }

    @Test
    void deletingADraftVoucherOverHttpSucceeds() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();
        long version = rowOf(tenant, id).version();

        mvc.perform(delete(SampleVoucherController.BASE_PATH + "/" + id)
                        .header("If-Match", "\"" + version + "\"")
                        .with(authentication(tokenOf(tenant, CREATOR))))
                .andExpect(status().isNoContent());

        assertThat(countOf(tenant, id)).isZero();
    }

    // ---- sửa dòng con và version của gốc ----

    @Test
    void editingALineBumpsTheRootVersionAndRejectsStaleVersions() {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();
        addLine(tenant, id, 1, "2.5000", "1000.0000");
        long v0 = rowOf(tenant, id).version();

        SampleVoucher edited = as(
                tenant,
                CREATOR,
                () -> service.editLine(id, v0, 1, new BigDecimal("4.0000"), new BigDecimal("1000.0000")));

        // ETag của gốc đổi theo mỗi lần sửa dòng: người giữ ETag cũ nhận 409 thay vì ghi đè.
        assertThat(edited.getVersion()).isEqualTo(v0 + 1);
        assertThat(rowOf(tenant, id).version()).isEqualTo(v0 + 1);
        assertThat(lineQuantity(tenant, id, 1)).isEqualByComparingTo("4.0000");
        Throwable stale = catchThrowable(() -> as(
                tenant,
                CREATOR,
                () -> service.editLine(id, v0, 1, new BigDecimal("5.0000"), new BigDecimal("1000.0000"))));
        assertThat(stale)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        business -> assertThat(business.errorCode()).isEqualTo(CommonErrorCode.CONFLICT));
        assertThat(lineQuantity(tenant, id, 1)).isEqualByComparingTo("4.0000");
        assertThat(rowOf(tenant, id).version()).isEqualTo(v0 + 1);
    }

    @Test
    void concurrentLineEditsWithTheSameVersionHaveOneWinnerAndNoDeadlock() {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();
        addLine(tenant, id, 1, "2.5000", "1000.0000");
        long v0 = rowOf(tenant, id).version();

        List<Outcome<SampleVoucher>> outcomes = Concurrency.runTogether(
                2,
                TIMEOUT,
                () -> as(
                        tenant,
                        CREATOR,
                        () -> service.editLine(id, v0, 1, new BigDecimal("7.0000"), new BigDecimal("1000.0000"))));

        // Khóa PESSIMISTIC_FORCE_INCREMENT xếp hàng hai lần sửa: người đến sau thấy version đã tăng và nhận CONFLICT
        // (409),
        // không phải deadlock 40P01 (sẽ ra 503).
        assertThat(outcomes).filteredOn(Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> !outcome.isSuccess())
                .singleElement()
                .satisfies(loser -> assertThat(loser.error())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                business -> assertThat(business.errorCode()).isEqualTo(CommonErrorCode.CONFLICT)));
        assertThat(rowOf(tenant, id).version()).isEqualTo(v0 + 1);
    }

    @Test
    void lineAuditRecordsTheVoucherReferenceAsAnId() {
        UUID tenant = UUID.randomUUID();
        UUID id = createVoucher(tenant).requireId();
        addLine(tenant, id, 1, "2.5000", "1000.0000");
        UUID lineId = lineIdOf(tenant, id, 1);

        Map<String, Object> changes = as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> readChanges(jdbc.sql("""
                        select changes::text from plt.audit_log
                        where entity_id = :lineId and action = 'INSERT'
                        """)
                        .param("lineId", lineId)
                        .query(String.class)
                        .single())));

        // Tham chiếu về chứng từ ghi là id (chuỗi UUID), không phải đối tượng hay toString của thực thể.
        assertThat(changes).containsEntry("sampleVoucher", Map.of("new", id.toString()));
        assertThat(changes).containsEntry("lineNo", Map.of("new", 1));
    }

    // ---- cách ly tenant ----

    @Test
    void otherTenantCannotSeeOrChangeTheVoucher() throws Exception {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID id = createVoucher(tenantA).requireId();
        addLine(tenantA, id, 1, "2.5000", "1000.0000");
        as(tenantA, CREATOR, () -> service.submit(id));

        assertThat(countOf(tenantB, id)).isZero();
        assertThat(lineCount(tenantB, id)).isZero();
        Throwable approve = catchThrowable(() -> as(tenantB, APPROVER_ONE, () -> service.approve(id)));
        assertThat(approve)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        business -> assertThat(business.errorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
        mvc.perform(delete(SampleVoucherController.BASE_PATH + "/" + id)
                        .header("If-Match", "\"0\"")
                        .with(authentication(tokenOf(tenantB, CREATOR))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        assertThat(rowOf(tenantA, id).status()).isEqualTo("PENDING_APPROVAL");
    }

    // ---- dựng dữ liệu và đọc lại ----

    private static final UUID APPROVER_ONE = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");

    private SampleVoucher createVoucher(UUID tenant) {
        return as(
                tenant,
                CREATOR,
                () -> service.create(
                        ORG_UNIT,
                        DOC_DATE,
                        "SV" + UUID.randomUUID().toString().substring(0, 8),
                        new BigDecimal("5000")));
    }

    private void addLine(UUID tenant, UUID id, int lineNo, String quantity, String unitPrice) {
        long version = rowOf(tenant, id).version();
        as(
                tenant,
                CREATOR,
                () -> service.addLine(id, version, lineNo, new BigDecimal(quantity), new BigDecimal(unitPrice)));
    }

    /** Chứng từ có một dòng, đã gửi duyệt và được người khác duyệt. */
    private UUID approvedVoucher(UUID tenant) {
        UUID id = createVoucher(tenant).requireId();
        addLine(tenant, id, 1, "2.5000", "1000.0000");
        as(tenant, CREATOR, () -> service.submit(id));
        as(tenant, APPROVER_ONE, () -> service.approve(id));
        return id;
    }

    private record VoucherRow(
            String status,
            @Nullable String docNo,
            @Nullable LocalDate retentionUntil,
            String retentionClass,
            @Nullable String contentHash,
            String code,
            long version) {}

    private VoucherRow rowOf(UUID tenant, UUID id) {
        return as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> jdbc.sql("""
                        select status, doc_no, retention_until, retention_class, content_hash, code, version
                        from tst.sample_voucher where id = :id
                        """)
                        .param("id", id)
                        .query((rs, rowNum) -> new VoucherRow(
                                rs.getString("status"),
                                rs.getString("doc_no"),
                                rs.getObject("retention_until", LocalDate.class),
                                rs.getString("retention_class"),
                                rs.getString("content_hash"),
                                rs.getString("code"),
                                rs.getLong("version")))
                        .single()));
    }

    private long countOf(UUID tenant, UUID id) {
        return as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> jdbc.sql("select count(*) from tst.sample_voucher where id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()));
    }

    private long lineCount(UUID tenant, UUID id) {
        return as(
                tenant,
                CREATOR,
                () -> tx.execute(
                        status -> jdbc.sql("select count(*) from tst.sample_voucher_line where sample_voucher_id = :id")
                                .param("id", id)
                                .query(Long.class)
                                .single()));
    }

    private BigDecimal lineQuantity(UUID tenant, UUID id, int lineNo) {
        return as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> jdbc.sql("""
                        select quantity from tst.sample_voucher_line
                        where sample_voucher_id = :id and line_no = :lineNo
                        """)
                        .param("id", id)
                        .param("lineNo", lineNo)
                        .query(BigDecimal.class)
                        .single()));
    }

    private UUID lineIdOf(UUID tenant, UUID id, int lineNo) {
        return as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> jdbc.sql("""
                        select id from tst.sample_voucher_line
                        where sample_voucher_id = :id and line_no = :lineNo
                        """)
                        .param("id", id)
                        .param("lineNo", lineNo)
                        .query(UUID.class)
                        .single()));
    }

    /** Chạy một câu SQL viết tay (bỏ qua ứng dụng) dưới tenant và trả SQLState của lỗi database; {@code null} nếu không lỗi. */
    private @Nullable String sqlStateOf(UUID tenant, String sql, UUID id) {
        Throwable thrown = catchThrowable(() -> as(
                tenant,
                CREATOR,
                () -> tx.execute(status -> jdbc.sql(sql).param("id", id).update())));
        return thrown == null ? null : SqlStates.of(thrown);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readChanges(String changesJson) {
        return json.read(changesJson, Map.class);
    }

    // ---- ngữ cảnh chạy ----

    /**
     * Người dùng của test: có quyền gửi duyệt ({@code tst.voucher:create}, mà {@code SampleVoucherService.submit} đòi) và chỉ
     * quyền đó; các thao tác trần của service mẫu (duyệt, ghi sổ, sửa dòng) không kiểm quyền.
     */
    private static MepAuthenticationToken tokenOf(UUID tenant, UUID user) {
        Set<PermissionGrant> grants = Set.of(new PermissionGrant("tst.voucher:create", null));
        return new MepAuthenticationToken(new CurrentUser(user, tenant, "tester", "tester", grants));
    }

    /**
     * Chạy {@code action} dưới tenant và người dùng đăng nhập {@code user}: gắn cả {@code SecurityContext} (khung chứng từ lấy
     * người duyệt từ {@code CurrentUser}) lẫn {@code TenantContext} (tenant của transaction, người lập {@code createdBy}),
     * rồi trả security context về rỗng.
     */
    private static <T> T as(UUID tenant, UUID user, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(tokenOf(tenant, user));
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
