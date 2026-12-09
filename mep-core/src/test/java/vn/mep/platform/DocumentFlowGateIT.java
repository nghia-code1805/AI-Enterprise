package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpHeaders.ETAG;
import static org.springframework.http.HttpHeaders.IF_MATCH;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.newIdempotencyKey;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.Concurrency.Outcome;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucherApprovedHandler;
import vn.mep.testsupport.sample.SampleVoucherController;
import vn.mep.testsupport.sample.SampleVoucherService;

/**
 * Cổng M5: một chứng từ mẫu ({@code SampleVoucher}) đi hết luồng của khung dùng chung, chứng minh các việc của mốc ghép được
 * với nhau trên PostgreSQL thật. Người lập tạo và gửi duyệt, người khác duyệt qua HTTP (chuỗi bảo mật, {@code TenantContextFilter},
 * {@code Idempotency-Key}, {@code ETag}/{@code If-Match}, {@code @PreAuthorize}, {@code ProblemDetail}); duyệt đủ cấp thì chứng từ
 * được cấp số, có hạn lưu và đúng một sự kiện {@code tst.SampleVoucherApproved} nằm trong outbox cùng transaction; worker
 * ({@code OutboxProcessor}) chạy handler dưới {@code SystemActor} có quyền {@code tst.voucher:post}, ghi sổ chứng từ (mã băm),
 * change feed báo từng thay đổi, và nhật ký thay đổi ghi ai, từ đâu, cũ và mới.
 * <p>
 * Request đi qua MockMvc với principal dựng sẵn ({@code MepAuthenticationToken} mang các quyền {@code tst.voucher:*}) bằng
 * {@code authentication(...)}, như {@code DocumentLifecycleIT} và {@code IdempotencyIT}: bean {@code JwtDecoder} và bộ chuyển
 * claim đã có {@code SecurityWebIT}, {@code UpdatesApiIT}, {@code KeycloakIT} kiểm; dùng token ký tay ở đây phải đặt
 * {@code issuer-uri} bằng {@code @DynamicPropertySource}, tách một context Spring riêng khỏi các IT worker khác. Mã quyền
 * {@code tst.voucher:*} nằm ở principal của test, không ở cấu hình của lõi.
 * <p>
 * Mọi IT dùng chung một database và {@code processBatch} lấy sự kiện đến hạn của mọi tenant, nên mỗi test dùng tenant ngẫu nhiên
 * của riêng mình và chỉ khẳng định về chứng từ, sự kiện của chính nó (không về số dòng toàn bảng). Đồng hồ là
 * {@code MutableClock} (đặt lại về một mốc cố định trước mỗi test); năm của số chứng từ và hạn lưu lấy từ chính bean {@code Clock}
 * này, không viết cứng, nên số chứng từ đầu tiên của tenant là {@code SV-<năm>-000001}.
 */
@MepWorkerIntegrationTest
class DocumentFlowGateIT {

    private static final String VOUCHERS = SampleVoucherController.BASE_PATH;
    private static final String UPDATES = "/api/updates";
    private static final String TOPIC = SampleVoucherService.AGGREGATE_TYPE;
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String REPLAYED = "Idempotent-Replayed";

    private static final String CREATE = "tst.voucher:create";
    private static final String UPDATE = "tst.voucher:update";
    private static final String READ = "tst.voucher:read";
    private static final String APPROVE = "tst.voucher:approve";

    @Autowired
    MockMvc mvc;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    SampleVoucherService service;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PlatformJson json;

    @Autowired
    Clock clock;

    /** Cờ ném lỗi và hàng rào nằm ở bean dùng chung của context: dù test nào bật cũng không được rò sang test khác. */
    @AfterEach
    void resetServiceTestHooks() {
        service.failAfterPublish(false);
        service.pauseApprovalsAfterVersionCheck(null);
    }

    // ---- luồng đầy đủ ----

    @Test
    void fullFlowPublishesOneEventThatTheWorkerPosts() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ);
        MepAuthenticationToken approver = user(tenant, APPROVE, READ);
        String versionBefore = updates(creator, null).version();

        // A tạo, A gửi duyệt, B duyệt: mỗi POST kèm Idempotency-Key, duyệt kèm If-Match là ETag của lần đọc trước.
        MvcResult created = mvc.perform(postJson(VOUCHERS, createBody("5000")).with(authentication(creator)))
                .andExpect(status().isCreated())
                .andExpect(header().string(ETAG, "\"0\""))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.amount").value("5000"))
                .andExpect(jsonPath("$.docNo").doesNotExist())
                .andReturn();
        UUID id = idOf(created);
        assertThat(created.getResponse().getHeader("Location")).isEqualTo(VOUCHERS + "/" + id);

        MvcResult submitted = mvc.perform(submitRequest(creator, id))
                .andExpect(status().isOk())
                .andExpect(header().string(ETAG, "\"1\""))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andReturn();
        assertThat(eventsOf(tenant, id)).as("chưa duyệt thì chưa có sự kiện").isEmpty();

        String firstNumber = documentNumber(1);
        String approveKey = newIdempotencyKey();
        MvcResult approved = mvc.perform(approveRequest(approver, id, etagOf(submitted), approveKey))
                .andExpect(status().isOk())
                .andExpect(header().string(ETAG, "\"2\""))
                .andExpect(header().doesNotExist(REPLAYED))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.docNo").value(firstNumber))
                .andReturn();

        // Chứng từ: có số, hạn lưu 31/12 của (năm chứng từ + 10), chưa có mã băm.
        assertThat(voucherRow(tenant, id)).satisfies(row -> {
            assertThat(row.status()).isEqualTo("APPROVED");
            assertThat(row.docNo()).isEqualTo(firstNumber);
            assertThat(row.retentionUntil()).isEqualTo(retentionUntilOfToday());
            assertThat(row.contentHash()).isNull();
        });
        // Outbox: đúng một sự kiện PENDING của chứng từ này, nội dung mang số chứng từ và số tiền (chuỗi).
        assertThat(eventsOf(tenant, id)).singleElement().satisfies(event -> {
            assertThat(event.status()).isEqualTo("PENDING");
            assertThat(event.eventType()).isEqualTo("tst.SampleVoucherApproved");
            assertThat(event.aggregateType()).isEqualTo(TOPIC);
            assertThat(readMap(event.payload()))
                    .containsEntry("voucherId", id.toString())
                    .containsEntry("docNo", firstNumber)
                    .containsEntry("amount", "5000");
        });

        // Gửi lại đúng yêu cầu duyệt (cùng Idempotency-Key, cùng nội dung, cùng If-Match cũ): bộ lọc phát lại phản hồi
        // đã lưu
        // chứ không chạy lại. Chạy lại thì If-Match cũ đã lệch phiên bản (409), nên 200 + Idempotent-Replayed là bằng
        // chứng
        // yêu cầu không tới service; và vẫn chỉ một sự kiện, một số chứng từ.
        MvcResult replayed = mvc.perform(approveRequest(approver, id, etagOf(submitted), approveKey))
                .andExpect(status().isOk())
                .andExpect(header().string(REPLAYED, "true"))
                .andExpect(header().string(ETAG, "\"2\""))
                .andReturn();
        assertThat(replayed.getResponse().getContentAsString())
                .isEqualTo(approved.getResponse().getContentAsString());
        assertThat(eventsOf(tenant, id)).as("phát lại không ghi thêm sự kiện").hasSize(1);
        assertThat(voucherRow(tenant, id).docNo()).isEqualTo(firstNumber);
        // Change feed của người lập đã thấy chứng từ (tạo, gửi duyệt, duyệt cùng một id, gộp một lần).
        Updates afterApproval = updates(creator, versionBefore);
        assertThat(afterApproval.ids()).containsExactly(id.toString());

        // Worker chạy handler: sự kiện DONE, chứng từ POSTED có mã băm SHA-256.
        drainUntilDone(tenant, id);
        assertThat(eventsOf(tenant, id))
                .singleElement()
                .satisfies(event -> assertThat(event.status()).isEqualTo("DONE"));
        assertThat(voucherRow(tenant, id)).satisfies(row -> {
            assertThat(row.status()).isEqualTo("POSTED");
            assertThat(row.contentHash()).matches("[0-9a-f]{64}");
            assertThat(row.docNo()).isEqualTo(documentNumber(1));
        });
        mvc.perform(get(VOUCHERS + "/" + id).with(authentication(creator)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));

        // Việc ghi sổ của worker cũng đi vào change feed (người dùng đang giữ phiên bản sau lần duyệt thấy lại chứng
        // từ).
        assertThat(updates(creator, afterApproval.version()).ids()).containsExactly(id.toString());

        // Nhật ký thay đổi: bốn dòng đổi trạng thái, mỗi dòng ai làm, từ đâu, cũ và mới.
        List<AuditRow> audit = auditRows(tenant, id);
        assertThat(audit)
                .filteredOn(row -> row.action().equals("INSERT"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.actorKind()).isEqualTo("USER");
                    assertThat(row.actorId()).isEqualTo(userIdOf(creator));
                    assertThat(row.source()).isEqualTo("HTTP POST " + VOUCHERS);
                });
        assertThat(statusChange(audit, "PENDING_APPROVAL")).satisfies(row -> {
            assertThat(oldOf(row, "status")).isEqualTo("DRAFT");
            assertThat(row.actorKind()).isEqualTo("USER");
            assertThat(row.actorId()).isEqualTo(userIdOf(creator));
            assertThat(row.source()).isEqualTo("HTTP POST " + VOUCHERS + "/" + id + "/submit");
        });
        assertThat(statusChange(audit, "APPROVED")).satisfies(row -> {
            assertThat(oldOf(row, "status")).isEqualTo("PENDING_APPROVAL");
            assertThat(newOf(row, "docNo")).isEqualTo(documentNumber(1));
            assertThat(row.actorKind()).isEqualTo("USER");
            assertThat(row.actorId()).isEqualTo(userIdOf(approver));
            assertThat(row.source()).isEqualTo("HTTP POST " + VOUCHERS + "/" + id + "/approve");
        });
        assertThat(statusChange(audit, "POSTED")).satisfies(row -> {
            assertThat(oldOf(row, "status")).isEqualTo("APPROVED");
            assertThat(String.valueOf(newOf(row, "contentHash"))).matches("[0-9a-f]{64}");
            // Do worker: danh tính hệ thống, nguồn là handler (ADR 0017).
            assertThat(row.actorKind()).isEqualTo("SYSTEM");
            assertThat(row.actorId()).isEqualTo(TenantContext.SYSTEM_USER_ID);
            assertThat(row.source()).isEqualTo("outbox:" + SampleVoucherApprovedHandler.NAME);
        });
    }

    @Test
    void rollbackLeavesNoOutboxEventAndNoChange() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ);
        MepAuthenticationToken approver = user(tenant, APPROVE, READ);
        Pending voucher = pendingVoucher(creator);
        VoucherRow before = voucherRow(tenant, voucher.id());
        String versionBefore = updates(creator, null).version();
        String key = newIdempotencyKey();

        // Lỗi xảy ra sau khi đã ghi sự kiện và báo change feed: cả hai phải biến mất cùng chứng từ.
        service.failAfterPublish(true);
        try {
            mvc.perform(postJson(VOUCHERS + "/" + voucher.id() + "/approve", "{}", key)
                            .header(IF_MATCH, voucher.etag())
                            .with(authentication(approver)))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("MEP-API-INTERNAL"));
        } finally {
            service.failAfterPublish(false);
        }

        assertThat(eventsOf(tenant, voucher.id())).isEmpty();
        assertThat(voucherRow(tenant, voucher.id())).satisfies(row -> {
            assertThat(row.status()).isEqualTo("PENDING_APPROVAL");
            assertThat(row.docNo()).isNull();
            assertThat(row.retentionUntil()).isNull();
            assertThat(row.version()).isEqualTo(before.version());
        });
        Updates after = updates(creator, versionBefore);
        assertThat(after.ids()).isEmpty();
        assertThat(after.version()).isEqualTo(versionBefore);
        assertThat(auditRows(tenant, voucher.id()))
                .as("nhật ký của lần duyệt hỏng cũng rollback")
                .noneMatch(row -> isStatusChangeTo(row, "APPROVED"));

        // Phản hồi 500 không được lưu theo khóa: gửi lại cùng khóa, cùng ETag chạy lại thật và thành công.
        mvc.perform(postJson(VOUCHERS + "/" + voucher.id() + "/approve", "{}", key)
                        .header(IF_MATCH, voucher.etag())
                        .with(authentication(approver)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertThat(eventsOf(tenant, voucher.id()))
                .singleElement()
                .satisfies(event -> assertThat(event.status()).isEqualTo("PENDING"));
        drainUntilDone(tenant, voucher.id());
    }

    @Test
    void concurrentApprovalsOfOneVoucherSucceedOnce() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ);
        List<MepAuthenticationToken> approvers = List.of(user(tenant, APPROVE, READ), user(tenant, APPROVE, READ));
        Pending voucher = pendingVoucher(creator);
        AtomicInteger next = new AtomicInteger();

        // Hai người duyệt cùng If-Match (cùng ETag đã đọc), mỗi người một Idempotency-Key, gửi cùng lúc. Hàng rào ở
        // service
        // giữ cả hai sau bước kiểm If-Match và trước câu UPDATE: cả hai đều đã qua bước kiểm ETag (cùng thấy phiên bản
        // cũ), nên
        // người thua chắc chắn bị chặn bởi khóa lạc quan của câu UPDATE ... WHERE version = ? chứ không bởi bước kiểm
        // ETag
        // (nơi nó dừng nếu nạp chứng từ sau khi người kia commit): đường nào xảy ra không còn tùy thời điểm.
        CyclicBarrier barrier = new CyclicBarrier(2);
        service.pauseApprovalsAfterVersionCheck(barrier);
        List<Outcome<MvcResult>> outcomes;
        try {
            outcomes = Concurrency.runTogether(
                    2,
                    TIMEOUT,
                    () -> mvc.perform(
                                    approveRequest(approvers.get(next.getAndIncrement()), voucher.id(), voucher.etag()))
                            .andReturn());
        } finally {
            service.pauseApprovalsAfterVersionCheck(null);
        }

        assertThat(barrier.isBroken())
                .as("cả hai request tới được hàng rào (không bên nào hỏng hay quá hạn trước khi bên kia tới)")
                .isFalse();
        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        List<MvcResult> results = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
        assertThat(results.stream().map(result -> result.getResponse().getStatus()))
                .containsExactlyInAnyOrder(200, 409);
        MvcResult loser = results.stream()
                .filter(result -> result.getResponse().getStatus() == 409)
                .findFirst()
                .orElseThrow();
        assertThat(codeOf(loser)).isEqualTo("MEP-API-CONFLICT");

        assertThat(eventsOf(tenant, voucher.id()))
                .singleElement()
                .satisfies(event -> assertThat(event.status()).isEqualTo("PENDING"));
        assertThat(voucherRow(tenant, voucher.id())).satisfies(row -> {
            assertThat(row.status()).isEqualTo("APPROVED");
            assertThat(row.docNo()).matches(documentNumberPattern());
            assertThat(row.version()).isEqualTo(Long.parseLong(voucher.etag().replace("\"", "")) + 1);
        });
        // Ghi nhận ở nhật ký: đúng một lần chuyển sang APPROVED.
        assertThat(auditRows(tenant, voucher.id()))
                .filteredOn(row -> isStatusChangeTo(row, "APPROVED"))
                .hasSize(1);
        drainUntilDone(tenant, voucher.id());
    }

    @Test
    void concurrentApprovalsOfTwoVouchersGetDistinctNumbers() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ);
        MepAuthenticationToken approver = user(tenant, APPROVE, READ);
        String versionBefore = updates(creator, null).version();
        List<Pending> vouchers = List.of(pendingVoucher(creator), pendingVoucher(creator));
        AtomicInteger next = new AtomicInteger();

        List<Outcome<MvcResult>> outcomes = Concurrency.runTogether(2, TIMEOUT, () -> {
            Pending voucher = vouchers.get(next.getAndIncrement());
            return mvc.perform(approveRequest(approver, voucher.id(), voucher.etag()))
                    .andReturn();
        });

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(outcomes)
                .extracting(outcome ->
                        Objects.requireNonNull(outcome.value()).getResponse().getStatus())
                .containsExactly(200, 200);
        Set<String> numbers = vouchers.stream()
                .map(voucher -> voucherRow(tenant, voucher.id()).docNo())
                .collect(Collectors.toSet());
        // Tenant mới nên bộ cấp số mẫu cấp 1 và 2, mỗi chứng từ một số; không số nào trùng, không số nào bỏ trống.
        assertThat(numbers).containsExactlyInAnyOrder(documentNumber(1), documentNumber(2));
        for (Pending voucher : vouchers) {
            assertThat(eventsOf(tenant, voucher.id())).hasSize(1);
        }
        assertThat(updates(creator, versionBefore).ids())
                .containsExactlyInAnyOrder(
                        vouchers.get(0).id().toString(), vouchers.get(1).id().toString());
        drainUntilDone(tenant, vouchers.get(0).id(), vouchers.get(1).id());
    }

    // ---- quy tắc của khung chứng từ qua HTTP ----

    @Test
    void creatorCannotApprove() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        // Người lập cũng có quyền duyệt: bị chặn vì là người lập, không phải vì thiếu quyền.
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ, APPROVE);
        MepAuthenticationToken approver = user(tenant, APPROVE, READ);
        Pending voucher = pendingVoucher(creator);

        mvc.perform(approveRequest(creator, voucher.id(), voucher.etag()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));

        assertThat(voucherRow(tenant, voucher.id())).satisfies(row -> {
            assertThat(row.status()).isEqualTo("PENDING_APPROVAL");
            assertThat(row.docNo()).isNull();
        });
        assertThat(eventsOf(tenant, voucher.id())).isEmpty();
        // Người khác duyệt được ngay sau đó, với cùng ETag (lần duyệt bị từ chối không đổi phiên bản).
        mvc.perform(approveRequest(approver, voucher.id(), voucher.etag()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        drainUntilDone(tenant, voucher.id());
    }

    @Test
    void editingAfterApprovalIsRejected() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ);
        MepAuthenticationToken approver = user(tenant, APPROVE, READ);
        Pending voucher = pendingVoucher(creator);

        // Đang chờ duyệt cũng không sửa được.
        mvc.perform(amountRequest(creator, voucher.id(), voucher.etag(), "9000"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));

        MvcResult approved = mvc.perform(approveRequest(approver, voucher.id(), voucher.etag()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(amountRequest(creator, voucher.id(), etagOf(approved), "9000"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));

        assertThat(voucherRow(tenant, voucher.id())).satisfies(row -> {
            assertThat(row.status()).isEqualTo("APPROVED");
            assertThat(row.amount()).isEqualTo("5000");
        });
        drainUntilDone(tenant, voucher.id());
    }

    @Test
    void auditLogHasOldAndNewAmount() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ);
        UUID id = idOf(mvc.perform(postJson(VOUCHERS, createBody("5000")).with(authentication(creator)))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(amountRequest(creator, id, "\"0\"", "7000"))
                .andExpect(status().isOk())
                .andExpect(header().string(ETAG, "\"1\""))
                .andExpect(jsonPath("$.amount").value("7000"));

        assertThat(auditRows(tenant, id))
                .filteredOn(row -> row.action().equals("UPDATE"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.changes()).containsOnlyKeys("amount");
                    assertThat(oldOf(row, "amount")).isEqualTo("5000");
                    assertThat(newOf(row, "amount")).isEqualTo("7000");
                    assertThat(row.actorKind()).isEqualTo("USER");
                    assertThat(row.actorId()).isEqualTo(userIdOf(creator));
                    assertThat(row.source()).isEqualTo("HTTP PUT " + VOUCHERS + "/" + id + "/amount");
                });
    }

    // ---- ý kiến người duyệt (ADR 0026) ----

    @Test
    void decisionCommentsTravelOverHttpAndAppearInTheHistory() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MepAuthenticationToken creator = user(tenant, CREATE, UPDATE, READ);
        MepAuthenticationToken approver = user(tenant, APPROVE, READ);
        UUID id = idOf(mvc.perform(postJson(VOUCHERS, createBody("5000")).with(authentication(creator)))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(VOUCHERS + "/" + id + "/submit", "{\"comment\":\"  Nhờ duyệt trước thứ Sáu \"}")
                                .with(authentication(creator)))
                .andExpect(status().isOk())
                .andReturn();
        String etag = etagOf(submitted);

        // Trả về mà thiếu ý kiến: 400 theo field, chứng từ không đổi.
        mvc.perform(postJson(VOUCHERS + "/" + id + "/return", "{}")
                        .header(IF_MATCH, etag)
                        .with(authentication(approver)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("comment"));
        mvc.perform(get(VOUCHERS + "/" + id).with(authentication(approver)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));

        mvc.perform(postJson(VOUCHERS + "/" + id + "/return", "{\"comment\":\"Sai số tiền, kiểm lại hợp đồng\"}")
                        .header(IF_MATCH, etag)
                        .with(authentication(approver)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));

        mvc.perform(get(VOUCHERS + "/" + id + "/history").with(authentication(approver)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].action").value("SUBMIT"))
                .andExpect(jsonPath("$[0].comment").value("Nhờ duyệt trước thứ Sáu"))
                .andExpect(jsonPath("$[0].actorId")
                        .value(TestPrincipals.userIdOf(creator).toString()))
                .andExpect(jsonPath("$[1].action").value("RETURN"))
                .andExpect(jsonPath("$[1].comment").value("Sai số tiền, kiểm lại hợp đồng"))
                .andExpect(jsonPath("$[1].separationException").value(false));

        // Người không có quyền đọc không xem được lịch sử.
        mvc.perform(get(VOUCHERS + "/" + id + "/history").with(authentication(user(tenant, CREATE))))
                .andExpect(status().isForbidden());
    }

    // ---- dựng yêu cầu ----

    private static String createBody(String amount) {
        return "{\"code\":\"GATE-" + UUID.randomUUID().toString().substring(0, 8) + "\",\"amount\":\"" + amount + "\"}";
    }

    private static MockHttpServletRequestBuilder submitRequest(MepAuthenticationToken by, UUID id) {
        return postJson(VOUCHERS + "/" + id + "/submit", "{}").with(authentication(by));
    }

    private static MockHttpServletRequestBuilder approveRequest(MepAuthenticationToken by, UUID id, String etag) {
        return approveRequest(by, id, etag, newIdempotencyKey());
    }

    private static MockHttpServletRequestBuilder approveRequest(
            MepAuthenticationToken by, UUID id, String etag, String idempotencyKey) {
        return postJson(VOUCHERS + "/" + id + "/approve", "{}", idempotencyKey)
                .header(IF_MATCH, etag)
                .with(authentication(by));
    }

    private static MockHttpServletRequestBuilder amountRequest(
            MepAuthenticationToken by, UUID id, String etag, String amount) {
        return put(VOUCHERS + "/" + id + "/amount")
                .contentType(MediaType.APPLICATION_JSON)
                .header(IF_MATCH, etag)
                .content("{\"amount\":\"" + amount + "\"}")
                .with(authentication(by));
    }

    /** Chứng từ đã tạo và gửi duyệt (qua HTTP), kèm {@code ETag} của lần gửi duyệt để người duyệt dùng làm {@code If-Match}. */
    private Pending pendingVoucher(MepAuthenticationToken creator) throws Exception {
        UUID id = idOf(mvc.perform(postJson(VOUCHERS, createBody("5000")).with(authentication(creator)))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(submitRequest(creator, id))
                .andExpect(status().isOk())
                .andReturn();
        return new Pending(id, etagOf(submitted));
    }

    private record Pending(UUID id, String etag) {}

    private static UUID idOf(MvcResult result) throws Exception {
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    private static String etagOf(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getHeader(ETAG), "ETag");
    }

    private static String codeOf(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.code");
    }

    /** Người dùng mới (id ngẫu nhiên) của {@code tenant} với đúng các mã quyền cho trước (mỗi quyền áp cho toàn tenant). */
    private static MepAuthenticationToken user(UUID tenant, String... permissions) {
        return TestPrincipals.newUser(tenant, permissions);
    }

    private static UUID userIdOf(MepAuthenticationToken token) {
        return TestPrincipals.userIdOf(token);
    }

    // ---- số chứng từ và hạn lưu theo đồng hồ của context ----

    /** Năm của ngày chứng từ: chứng từ mẫu lấy ngày hôm nay theo bean {@code Clock} của context. */
    private int documentYear() {
        return LocalDate.now(clock).getYear();
    }

    /** Số chứng từ thứ {@code sequence} của một tenant mới trong năm hiện tại của đồng hồ: {@code SV-<năm>-<6 chữ số>}. */
    private String documentNumber(int sequence) {
        return String.format("SV-%d-%06d", documentYear(), sequence);
    }

    private String documentNumberPattern() {
        return "SV-" + documentYear() + "-\\d{6}";
    }

    /** Hạn lưu của chứng từ lập hôm nay (nhóm R10): 31/12 của (năm chứng từ + 10). */
    private LocalDate retentionUntilOfToday() {
        return LocalDate.of(documentYear() + 10, 12, 31);
    }

    // ---- change feed ----

    private record Updates(String version, List<String> ids) {}

    /** {@code GET /api/updates}: phiên bản trả về và id của topic chứng từ mẫu đã đổi kể từ {@code since} ({@code null}: lần hỏi đầu). */
    private Updates updates(MepAuthenticationToken by, @Nullable String since) throws Exception {
        MockHttpServletRequestBuilder request = get(UPDATES).with(authentication(by));
        if (since != null) {
            request.param("since", since);
        }
        String body = mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        List<Object> ids = JsonPath.read(body, "$.changes[?(@.topic == '" + TOPIC + "')].ids[*]");
        return new Updates(
                JsonPath.read(body, "$.version"),
                ids.stream().map(String::valueOf).toList());
    }

    // ---- worker ----

    /**
     * Chạy {@code processBatch} tới khi sự kiện của chứng từ thành {@code DONE}. Một lượt xử lý tối đa một lô sự kiện đến hạn của
     * mọi tenant (có thể còn sự kiện của IT khác cùng database), nên lặp có giới hạn thay vì tin một lượt là đủ.
     */
    private void drainUntilDone(UUID tenant, UUID... ids) {
        for (int round = 0; round < 10; round++) {
            processor.processBatch();
            if (Stream.of(ids)
                    .allMatch(id -> eventsOf(tenant, id).stream()
                            .allMatch(event -> event.status().equals("DONE")))) {
                return;
            }
        }
        throw new AssertionError("Sự kiện của các chứng từ " + List.of(ids) + " chưa DONE sau 10 lượt xử lý: "
                + Stream.of(ids).map(id -> eventsOf(tenant, id)).toList());
    }

    // ---- đọc database (dưới RLS của tenant) ----

    private <T> T inTenant(UUID tenant, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantContext.callAs(tenant, TenantContext.SYSTEM_USER_ID, () -> tx.execute(status -> action.get())));
    }

    private record VoucherRow(
            String status,
            @Nullable String docNo,
            @Nullable LocalDate retentionUntil,
            @Nullable String contentHash,
            String amount,
            long version) {}

    private VoucherRow voucherRow(UUID tenant, UUID id) {
        return inTenant(
                tenant,
                () -> jdbc.sql("""
                                select status, doc_no, retention_until, content_hash, amount::text as amount, version
                                from tst.sample_voucher where id = :id
                                """)
                        .param("id", id)
                        .query((rs, rowNum) -> new VoucherRow(
                                rs.getString("status"),
                                rs.getString("doc_no"),
                                rs.getObject("retention_until", LocalDate.class),
                                rs.getString("content_hash"),
                                rs.getString("amount"),
                                rs.getLong("version")))
                        .single());
    }

    private record EventRow(String status, String eventType, String aggregateType, String payload) {}

    private List<EventRow> eventsOf(UUID tenant, UUID aggregateId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("""
                                select status, event_type, aggregate_type, payload::text as payload
                                from plt.outbox_event where aggregate_id = :id order by id
                                """)
                        .param("id", aggregateId)
                        .query((rs, rowNum) -> new EventRow(
                                rs.getString("status"),
                                rs.getString("event_type"),
                                rs.getString("aggregate_type"),
                                rs.getString("payload")))
                        .list());
    }

    private record AuditRow(
            UUID actorId, String actorKind, @Nullable String source, String action, Map<String, Object> changes) {}

    private List<AuditRow> auditRows(UUID tenant, UUID entityId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("""
                                select actor_id, actor_kind, source, action, changes::text as changes, occurred_at
                                from plt.audit_log where entity_id = :entityId order by occurred_at, id
                                """)
                        .param("entityId", entityId)
                        .query((rs, rowNum) -> new AuditRow(
                                rs.getObject("actor_id", UUID.class),
                                rs.getString("actor_kind"),
                                rs.getString("source"),
                                rs.getString("action"),
                                readMap(rs.getString("changes"))))
                        .list());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMap(String jsonText) {
        return json.read(jsonText, Map.class);
    }

    private static boolean isStatusChangeTo(AuditRow row, String newStatus) {
        return row.action().equals("UPDATE")
                && row.changes().get("status") instanceof Map<?, ?> change
                && newStatus.equals(change.get("new"));
    }

    /** Dòng nhật ký UPDATE đổi {@code status} sang {@code newStatus}; phải có đúng một. */
    private static AuditRow statusChange(List<AuditRow> rows, String newStatus) {
        List<AuditRow> matching =
                rows.stream().filter(row -> isStatusChangeTo(row, newStatus)).toList();
        assertThat(matching).as("dòng nhật ký đổi status sang " + newStatus).hasSize(1);
        return matching.get(0);
    }

    private static @Nullable Object oldOf(AuditRow row, String property) {
        return ((Map<?, ?>) row.changes().get(property)).get("old");
    }

    private static @Nullable Object newOf(AuditRow row, String property) {
        return ((Map<?, ?>) row.changes().get(property)).get("new");
    }
}
