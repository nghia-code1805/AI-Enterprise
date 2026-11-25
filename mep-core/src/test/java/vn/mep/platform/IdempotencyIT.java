package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.web.ApiRequests.IDEMPOTENCY_KEY;
import static vn.mep.testsupport.web.ApiRequests.newIdempotencyKey;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.web.idempotency.IdempotencyRecord;
import vn.mep.platform.internal.web.idempotency.IdempotencyRecordRepository;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.Concurrency.Outcome;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.SqlCounter;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentController;
import vn.mep.testsupport.sample.SampleDocumentRepository;
import vn.mep.testsupport.sample.SampleDocumentService;
import vn.mep.testsupport.sample.SampleStatus;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Cổng M4: {@code POST} gửi hai lần cùng {@code Idempotency-Key} chỉ ghi một lần, lần sau nhận lại đúng phản hồi đã
 * lưu (ADR 0014). Chạy qua chuỗi bảo mật thật (CORS, {@code TenantContextFilter}, kiểm quyền) trên PostgreSQL thật:
 * advisory lock, RLS của {@code plt.idempotency_record} và transaction bao cả request là hành vi của database, không
 * giả lập được.
 * <p>
 * Mọi IT dùng chung một database: mỗi test sinh mã chứng từ và khóa riêng, chỉ đếm theo mã của mình. Bản ghi khóa
 * hết hạn sau 24 giờ theo {@code MutableClock}, đồng hồ được đặt lại trước mỗi test.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@Import({SampleDocumentService.class, SampleDocumentController.class})
@WithMepUser(permissions = {"tst.sample:create", "tst.sample:read", "tst.sample:update"})
class IdempotencyIT {

    private static final String DOCUMENTS = SampleDocumentController.BASE_PATH;
    private static final String REPLAYED = "Idempotent-Replayed";
    private static final String WEB_ORIGIN = "http://localhost:4200";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Set<String> SAMPLE_PERMISSIONS = Set.of("tst.sample:create", "tst.sample:read");

    @Autowired
    MockMvc mvc;

    @Autowired
    SampleDocumentRepository repository;

    @Autowired
    IdempotencyRecordRepository records;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    /**
     * Cổng M4. Lần đầu ghi chứng từ và trả 201 kèm {@code Location}, {@code ETag}; lần hai cùng khóa, cùng body nhận
     * lại 201 với body giống từng byte, cùng các header đó và {@code Idempotent-Replayed: true}. Tenant A chỉ có một
     * chứng từ mang mã đó.
     */
    @Test
    void sameKeyTwiceWritesOnceAndReplays() throws Exception {
        String code = uniqueCode();
        String key = newIdempotencyKey();

        MvcResult first = mvc.perform(create(code, key))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andExpect(header().doesNotExist(REPLAYED))
                .andExpect(jsonPath("$.code").value(code))
                .andReturn();

        MvcResult second = mvc.perform(create(code, key))
                .andExpect(status().isCreated())
                .andExpect(header().string(REPLAYED, "true"))
                .andReturn();

        assertThat(second.getResponse().getContentAsByteArray())
                .isNotEmpty()
                .isEqualTo(first.getResponse().getContentAsByteArray());
        assertThat(second.getResponse().getContentType())
                .isEqualTo(first.getResponse().getContentType());
        assertThat(second.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo("\"0\"");
        assertThat(second.getResponse().getHeader(HttpHeaders.LOCATION))
                .isEqualTo(first.getResponse().getHeader(HttpHeaders.LOCATION))
                .isEqualTo(DOCUMENTS + "/" + onlyDocument(TENANT_A, code).requireId());
        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(1);
    }

    @Test
    void sameKeyDifferentBodyIsUnprocessable() throws Exception {
        String code = uniqueCode();
        String otherCode = uniqueCode();
        String key = newIdempotencyKey();
        mvc.perform(create(code, key)).andExpect(status().isCreated());

        mvc.perform(create(otherCode, key))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-IDEMPOTENCY-KEY-REUSED"))
                .andExpect(header().doesNotExist(REPLAYED));

        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(1);
        assertThat(countSeenBy(TENANT_A, otherCode)).isZero();
    }

    @Test
    void postWithoutKeyIsRejectedAndWritesNothing() throws Exception {
        String code = uniqueCode();

        mvc.perform(post(DOCUMENTS).contentType(MediaType.APPLICATION_JSON).content(body(code)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-IDEMPOTENCY-KEY-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value(IDEMPOTENCY_KEY));

        assertThat(countSeenBy(TENANT_A, code)).isZero();
    }

    /**
     * Hai lần gửi cùng khóa chạy đồng thời: lần nào lấy được advisory lock trước thì ghi, lần kia chờ khóa rồi thấy bản
     * ghi đã commit (READ COMMITTED) nên phát lại. Hai phản hồi 201 cùng body, đúng một phản hồi là bản phát lại.
     */
    @Test
    void concurrentDuplicatesWriteOnce() {
        String code = uniqueCode();
        String key = newIdempotencyKey();
        // MockMvc không truyền SecurityContext sang luồng làm việc: mỗi request tự mang người dùng của @WithMepUser.
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        assertThat(user).isNotNull();

        List<Outcome<MvcResult>> outcomes = Concurrency.runTogether(
                2,
                TIMEOUT,
                () -> mvc.perform(create(code, key).with(authentication(user))).andReturn());

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        List<MvcResult> results = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
        assertThat(results)
                .allSatisfy(
                        result -> assertThat(result.getResponse().getStatus()).isEqualTo(201));
        assertThat(results.get(0).getResponse().getContentAsByteArray())
                .isEqualTo(results.get(1).getResponse().getContentAsByteArray());
        assertThat(results.stream()
                        .filter(result -> "true".equals(result.getResponse().getHeader(REPLAYED))))
                .hasSize(1);
        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(1);
    }

    /**
     * Phản hồi lỗi không được lưu: lần đầu thiếu quyền {@code tst.sample:create} (403 ở tầng service, đi qua bộ lọc như
     * một phản hồi thường), lần sau cùng người dùng, cùng khóa, cùng body và đủ quyền thì chạy thật và ghi đúng một lần.
     */
    @Test
    void failedRequestIsNotStoredSoRetryWithSameKeySucceeds() throws Exception {
        String code = uniqueCode();
        String key = newIdempotencyKey();
        MepAuthenticationToken withoutCreate = token(USER_A, TENANT_A, Set.of("tst.sample:read"));

        mvc.perform(create(code, key).with(authentication(withoutCreate)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        assertThat(storedRecord(TENANT_A, USER_A, key)).isEmpty();

        mvc.perform(create(code, key)).andExpect(status().isCreated()).andExpect(header().doesNotExist(REPLAYED));

        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(1);
        assertThat(storedRecord(TENANT_A, USER_A, key)).isPresent();
    }

    /**
     * Lỗi ràng buộc lộ ra ở lần flush cuối request, sau khi controller đã trả 201 và đặt {@code Location}, {@code ETag}
     * vào phản hồi đệm: mã quá 30 ký tự chỉ vấp {@code varchar(30)} khi {@code INSERT} chạy, mà service dùng
     * {@code save} không flush, nên câu đó chạy lúc bộ lọc lưu khóa ({@code saveAndFlush} flush cả persistence context)
     * hoặc commit. Phản hồi đệm bị bỏ: thân lỗi 409 không mang {@code ETag}/{@code Location} của lần ghi hỏng, còn
     * header CORS (do {@code CorsFilter} đặt trước bộ lọc) vẫn còn để trình duyệt đọc được thân lỗi. Không lưu gì,
     * nên gửi lại cùng khóa vẫn chạy lại (lại 409) chứ không phát lại. Trường hợp lỗi ném từ chính lệnh commit nằm ở
     * {@code IdempotencyFilterTest}.
     */
    @Test
    void commitFailureDiscardsBufferedHeaders() throws Exception {
        String tooLongCode = "IK-TOO-LONG-" + UUID.randomUUID();
        String key = newIdempotencyKey();

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(create(tooLongCode, key).header(HttpHeaders.ORIGIN, WEB_ORIGIN))
                    .andExpect(status().isConflict())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("MEP-API-DATA-INTEGRITY"))
                    .andExpect(header().doesNotExist(HttpHeaders.ETAG))
                    .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                    .andExpect(header().doesNotExist(REPLAYED))
                    .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_ORIGIN));
        }

        assertThat(countSeenBy(TENANT_A, tooLongCode)).isZero();
        assertThat(storedRecord(TENANT_A, USER_A, key)).isEmpty();
    }

    /** Trình duyệt chỉ đọc được header phát lại khi CORS liệt kê nó trong {@code Access-Control-Expose-Headers}. */
    @Test
    void replayHeaderIsExposedToTheWebOrigin() throws Exception {
        String code = uniqueCode();
        String key = newIdempotencyKey();
        mvc.perform(create(code, key)).andExpect(status().isCreated());

        MvcResult replay = mvc.perform(create(code, key).header(HttpHeaders.ORIGIN, WEB_ORIGIN))
                .andExpect(status().isCreated())
                .andExpect(header().string(REPLAYED, "true"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_ORIGIN))
                .andReturn();

        assertThat(replay.getResponse().getHeaders(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS).stream()
                        .flatMap(value -> Stream.of(value.split(",")))
                        .map(String::strip))
                .contains(REPLAYED, HttpHeaders.ETAG, HttpHeaders.LOCATION);
    }

    @Test
    void keysAreScopedPerUser() throws Exception {
        String code = uniqueCode();
        String key = newIdempotencyKey();
        UUID otherUserOfA = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");
        mvc.perform(create(code, key)).andExpect(status().isCreated());

        mvc.perform(create(code, key).with(authentication(token(otherUserOfA, TENANT_A, SAMPLE_PERMISSIONS))))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(REPLAYED));

        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(2);
    }

    /**
     * Cùng khóa ở tenant khác là khóa khác: tenant B ghi chứng từ của mình chứ không nhận phản hồi của tenant A. Người
     * dùng bên B cố ý mang cùng {@code userId} với {@code USER_A}, để chỉ còn tenant khác nhau: nếu khóa chỉ theo
     * {@code (người dùng, khóa)} thì tenant B sẽ nhận lại phản hồi của tenant A.
     */
    @Test
    void keysAreScopedPerTenant() throws Exception {
        String code = uniqueCode();
        String key = newIdempotencyKey();
        mvc.perform(create(code, key)).andExpect(status().isCreated());

        mvc.perform(create(code, key).with(authentication(token(USER_A, TENANT_B, SAMPLE_PERMISSIONS))))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(REPLAYED))
                .andExpect(jsonPath("$.tenantId").value(TENANT_B.toString()));

        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(1);
        assertThat(countSeenBy(TENANT_B, code)).isEqualTo(1);
        assertThat(storedRecord(TENANT_A, USER_A, key)).isPresent();
        assertThat(storedRecord(TENANT_B, USER_A, key)).isPresent();
    }

    /**
     * Bản ghi quá hạn (24 giờ, {@code mep.web.idempotency.ttl}) được coi như chưa có: cùng khóa ghi thêm chứng từ mới.
     * Bản ghi mới thay bản cũ, nên lần gửi tiếp theo phát lại phản hồi mới.
     */
    @Test
    void expiredKeyIsTreatedAsNew() throws Exception {
        String code = uniqueCode();
        String key = newIdempotencyKey();
        mvc.perform(create(code, key)).andExpect(status().isCreated());

        clock.advance(Duration.ofHours(24).plusSeconds(1));
        MvcResult afterExpiry = mvc.perform(create(code, key))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(REPLAYED))
                .andReturn();
        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(2);

        mvc.perform(create(code, key))
                .andExpect(status().isCreated())
                .andExpect(header().string(REPLAYED, "true"))
                .andExpect(content().bytes(afterExpiry.getResponse().getContentAsByteArray()));
        assertThat(countSeenBy(TENANT_A, code)).isEqualTo(2);
    }

    /**
     * Quy tắc flush của ADR 0014: {@code submit} chạy trong transaction bao request, {@code saveAndFlush} nên
     * {@code ETag} của phản hồi là {@code version} đã commit (không flush thì {@code version} chỉ tăng lúc bộ lọc
     * commit, sau khi phản hồi đã dựng với phiên bản cũ). Dùng ngay {@code ETag} đó cho {@code PUT} kế tiếp thì 200.
     */
    @Test
    void transitionResponseCarriesTheCommittedVersion() throws Exception {
        UUID id = draftDocument(TENANT_A);

        MvcResult submitted = mvc.perform(submit(id, "\"0\"", newIdempotencyKey()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(REPLAYED))
                .andReturn();

        SampleDocument stored = document(TENANT_A, id);
        assertThat(stored.getStatus()).isEqualTo(SampleStatus.PENDING_APPROVAL);
        assertThat(stored.getVersion()).isEqualTo(1L);
        String etag = submitted.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).isEqualTo(ETags.of(stored));

        mvc.perform(put(DOCUMENTS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.IF_MATCH, Objects.requireNonNull(etag))
                        .content(body(uniqueCode())))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"2\""));
    }

    /**
     * Phát lại không chạy lại service: không câu {@code INSERT}/{@code UPDATE} nào, {@code version} và
     * {@code updatedAt} giữ nguyên dù đồng hồ đã tiến, và phản hồi vẫn là 200 của lần đầu (chạy lại thật thì
     * {@code If-Match "0"} đã cũ và ra 409).
     */
    @Test
    void replayDoesNotRunTheServiceAgain() throws Exception {
        UUID id = draftDocument(TENANT_A);
        String key = newIdempotencyKey();
        MvcResult first =
                mvc.perform(submit(id, "\"0\"", key)).andExpect(status().isOk()).andReturn();
        SampleDocument afterFirst = document(TENANT_A, id);
        clock.advance(Duration.ofMinutes(5));

        SqlCounter.reset();
        MvcResult replay = mvc.perform(submit(id, "\"0\"", key))
                .andExpect(status().isOk())
                .andExpect(header().string(REPLAYED, "true"))
                .andReturn();
        SqlCounter.assertInsertCount(0);
        SqlCounter.assertUpdateCount(0);
        SqlCounter.assertDeleteCount(0);

        assertThat(replay.getResponse().getContentAsByteArray())
                .isEqualTo(first.getResponse().getContentAsByteArray());
        assertThat(replay.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo("\"1\"");
        SampleDocument afterReplay = document(TENANT_A, id);
        assertThat(afterReplay.getVersion()).isEqualTo(afterFirst.getVersion());
        Instant updatedAt = afterFirst.getUpdatedAt();
        assertThat(updatedAt).isNotNull();
        assertThat(afterReplay.getUpdatedAt()).isEqualTo(updatedAt);
    }

    /**
     * Transaction bao request của bộ lọc không để lại gì trên luồng, dù request xong theo cách nào (hoãn từ M4: ADR 0014).
     * MockMvc chạy request ngay trên luồng của test nên có thể nhìn thấy: nếu bộ lọc quên gỡ tài nguyên đã gắn
     * ({@code EntityManagerHolder}, {@code ConnectionHolder}) hoặc quên tắt đồng bộ hóa transaction, kết nối và phiên Hibernate
     * dính vào luồng và request kế tiếp trên luồng đó (luồng của máy chủ tái dùng) chạy nhầm trong transaction của request
     * trước, có thể là của tenant khác. Kiểm sau bốn kiểu kết thúc: thành công, phát lại, từ chối ở service (403), lỗi lúc flush
     * trước commit (409).
     */
    @Test
    void requestLeavesNoTransactionStateOnTheThread() throws Exception {
        String code = uniqueCode();
        String key = newIdempotencyKey();
        assertNoTransactionState("trước request nào");

        mvc.perform(create(code, key)).andExpect(status().isCreated());
        assertNoTransactionState("sau POST thành công");

        mvc.perform(create(code, key)).andExpect(status().isCreated()).andExpect(header().string(REPLAYED, "true"));
        assertNoTransactionState("sau POST phát lại");

        MepAuthenticationToken withoutCreate = token(USER_A, TENANT_A, Set.of("tst.sample:read"));
        mvc.perform(create(uniqueCode(), newIdempotencyKey()).with(authentication(withoutCreate)))
                .andExpect(status().isForbidden());
        assertNoTransactionState("sau POST bị từ chối quyền (403)");

        mvc.perform(create("IK-TOO-LONG-" + UUID.randomUUID(), newIdempotencyKey()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-DATA-INTEGRITY"));
        assertNoTransactionState("sau POST lỗi lúc flush (409)");
    }

    private static void assertNoTransactionState(String when) {
        assertThat(TransactionSynchronizationManager.getResourceMap())
                .as("tài nguyên còn gắn vào luồng " + when)
                .isEmpty();
        assertThat(TransactionSynchronizationManager.isSynchronizationActive())
                .as("đồng bộ hóa transaction còn bật " + when)
                .isFalse();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .as("transaction thật còn mở " + when)
                .isFalse();
    }

    private static MockHttpServletRequestBuilder create(String code, String key) {
        return postJson(DOCUMENTS, body(code), key);
    }

    private static MockHttpServletRequestBuilder submit(UUID id, String ifMatch, String key) {
        return post(DOCUMENTS + "/" + id + "/submit")
                .header(HttpHeaders.IF_MATCH, ifMatch)
                .header(IDEMPOTENCY_KEY, key);
    }

    private static String body(String code) {
        return "{\"code\":\"" + code + "\"}";
    }

    private static MepAuthenticationToken token(UUID userId, UUID tenantId, Set<String> permissions) {
        Set<PermissionGrant> grants = permissions.stream()
                .map(permission -> new PermissionGrant(permission, null))
                .collect(Collectors.toUnmodifiableSet());
        return new MepAuthenticationToken(new CurrentUser(userId, tenantId, "user-" + userId, "user", grants));
    }

    private UUID draftDocument(UUID tenantId) {
        return asTenant(tenantId, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("1000"))))
                .requireId();
    }

    private SampleDocument document(UUID tenantId, UUID id) {
        return asTenant(tenantId, () -> repository.findById(id).orElseThrow());
    }

    /** Số chứng từ mang đúng mã {@code code} mà {@code tenantId} nhìn thấy (qua RLS). */
    private long countSeenBy(UUID tenantId, String code) {
        return documentsSeenBy(tenantId, code).size();
    }

    private SampleDocument onlyDocument(UUID tenantId, String code) {
        List<SampleDocument> documents = documentsSeenBy(tenantId, code);
        assertThat(documents).hasSize(1);
        return documents.get(0);
    }

    private List<SampleDocument> documentsSeenBy(UUID tenantId, String code) {
        return Objects.requireNonNull(asTenant(
                tenantId,
                () -> tx.execute(status -> repository.findByCodeStartingWith(code).stream()
                        .filter(document -> document.getCode().equals(code))
                        .toList())));
    }

    /** Bản ghi khóa của {@code (tenant, người dùng, khóa)}; đọc trong transaction của tenant đó (RLS). */
    private Optional<IdempotencyRecord> storedRecord(UUID tenantId, UUID userId, String key) {
        return Objects.requireNonNull(
                asTenant(tenantId, () -> tx.execute(status -> records.findByUserIdAndIdempotencyKey(userId, key))));
    }

    /** Mã duy nhất trong cả lượt chạy (cột {@code code} dài tối đa 30 ký tự). */
    private static String uniqueCode() {
        return "IK-" + UUID.randomUUID().toString().substring(0, 18);
    }
}
