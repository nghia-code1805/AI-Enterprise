package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.ETags;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.Concurrency.Outcome;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentController;
import vn.mep.testsupport.sample.SampleDocumentRepository;
import vn.mep.testsupport.sample.SampleDocumentService;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Sửa có điều kiện qua HTTP thật trên PostgreSQL (ADR 0014): {@code GET} trả {@code ETag} mạnh theo {@code version},
 * {@code PUT} bắt buộc {@code If-Match}; thiếu là 428, sai dạng là 400, lệch phiên bản là 409 và dữ liệu không đổi.
 * Hai {@code PUT} cùng {@code If-Match} chạy đồng thời thì đúng một cái thắng.
 * <p>
 * Mọi IT dùng chung một database: mỗi test tạo chứng từ với mã riêng.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@Import({SampleDocumentService.class, SampleDocumentController.class})
@WithMepUser(permissions = {"tst.sample:read", "tst.sample:update"})
class ConditionalUpdateIT {

    private static final String BASE = "/api/test/sample-documents/";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    MockMvc mvc;

    @Autowired
    SampleDocumentRepository repository;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    EntityManager entityManager;

    @Autowired
    JdbcClient jdbc;

    @Test
    void getReturnsETagOfCurrentVersion() throws Exception {
        UUID id = create(TENANT_A);

        mvc.perform(get(BASE + id))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.version").value(0));

        bumpVersion(id);

        mvc.perform(get(BASE + id))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void updateWithCurrentETagSucceedsAndReturnsNextETag() throws Exception {
        UUID id = create(TENANT_A);
        String firstCode = uniqueCode();

        MvcResult first = mvc.perform(renameRequest(id, "\"0\"", firstCode))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value(firstCode))
                .andExpect(jsonPath("$.version").value(1))
                .andReturn();

        // ETag mới chính là version đã commit trong database, không phải bản tính ở bộ nhớ.
        long committed = versionInDatabase(id);
        assertThat(committed).isEqualTo(1L);
        assertThat(first.getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo(ETags.of(committed));
        assertThat(codeInDatabase(id)).isEqualTo(firstCode);

        // Dùng ETag nhận được cho lần sửa kế tiếp, không cần đọc lại.
        String secondCode = uniqueCode();
        mvc.perform(renameRequest(id, first.getResponse().getHeader(HttpHeaders.ETAG), secondCode))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"2\""))
                .andExpect(jsonPath("$.version").value(2));
        assertThat(versionInDatabase(id)).isEqualTo(2L);
        assertThat(codeInDatabase(id)).isEqualTo(secondCode);
    }

    /**
     * Proxy nén (nginx gzip, Cloudflare) đổi ETag mạnh thành yếu: client gửi lại {@code W/"0"} vẫn xác định đúng phiên
     * bản 0, nên được nhận như {@code "0"} (ADR 0014). Phiên bản lệch ở dạng yếu vẫn là 409.
     */
    @Test
    void updateWithWeakETagIsAcceptedLikeTheStrongOne() throws Exception {
        UUID id = create(TENANT_A);
        String code = uniqueCode();

        mvc.perform(renameRequest(id, "W/\"0\"", code))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.code").value(code));
        assertThat(codeInDatabase(id)).isEqualTo(code);
        assertThat(versionInDatabase(id)).isEqualTo(1L);

        mvc.perform(renameRequest(id, "W/\"0\"", uniqueCode()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
        assertThat(codeInDatabase(id)).isEqualTo(code);
    }

    @Test
    void updateWithStaleETagIsConflict() throws Exception {
        UUID id = create(TENANT_A);
        String codeBefore = codeInDatabase(id);
        bumpVersion(id);
        String codeAfterOtherUser = codeInDatabase(id);

        mvc.perform(renameRequest(id, "\"0\"", uniqueCode()))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.errors").isArray());

        assertThat(codeInDatabase(id)).isEqualTo(codeAfterOtherUser).isNotEqualTo(codeBefore);
        assertThat(versionInDatabase(id)).isEqualTo(1L);
    }

    @Test
    void updateWithoutIfMatchIsPreconditionRequired() throws Exception {
        UUID id = create(TENANT_A);
        String codeBefore = codeInDatabase(id);

        mvc.perform(put(BASE + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + uniqueCode() + "\"}"))
                .andExpect(status().is(428))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-PRECONDITION-REQUIRED"))
                .andExpect(jsonPath("$.status").value(428));

        assertThat(codeInDatabase(id)).isEqualTo(codeBefore);
        assertThat(versionInDatabase(id)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "W/*", "w/\"0\"", "\"0\", \"1\"", "0", "\"abc\"", "\"-1\""})
    void updateWithMalformedIfMatchIsInvalidParameter(String ifMatch) throws Exception {
        UUID id = create(TENANT_A);
        String codeBefore = codeInDatabase(id);

        mvc.perform(renameRequest(id, ifMatch, uniqueCode()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"))
                .andExpect(jsonPath("$.errors[0].field").value("If-Match"));

        assertThat(codeInDatabase(id)).isEqualTo(codeBefore);
        assertThat(versionInDatabase(id)).isZero();
    }

    /**
     * Hai người cùng đọc {@code ETag "0"} rồi cùng sửa: đúng một {@code PUT} được 200, {@code PUT} kia 409
     * {@code MEP-API-CONFLICT}, và {@code version} trong database tăng đúng một lần. Kẻ thua có thể bị chặn ở
     * {@code requireVersion} (người thắng đã commit trước khi nó nạp) hoặc ở {@code UPDATE ... WHERE version = ?} lúc
     * flush (cả hai cùng nạp bản 0); hai đường đều ra 409 nên test không phân biệt.
     */
    @Test
    void concurrentUpdatesWithSameETagLetOnlyOneWin() {
        UUID id = create(TENANT_A);
        String codeBefore = codeInDatabase(id);
        // MockMvc không truyền SecurityContext sang luồng làm việc: mỗi request tự mang đúng Authentication mà
        // @WithMepUser đã dựng cho luồng test này.
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        assertThat(user).isNotNull();
        List<String> codes = List.of(uniqueCode(), uniqueCode());
        AtomicInteger next = new AtomicInteger();

        List<Outcome<MvcResult>> outcomes = Concurrency.runTogether(2, TIMEOUT, () -> {
            String code = codes.get(next.getAndIncrement());
            return mvc.perform(renameRequest(id, "\"0\"", code).with(authentication(user)))
                    .andReturn();
        });

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        List<MvcResult> results = outcomes.stream().map(Outcome::value).toList();
        List<MvcResult> winners =
                results.stream().filter(r -> r.getResponse().getStatus() == 200).toList();
        List<MvcResult> losers =
                results.stream().filter(r -> r.getResponse().getStatus() == 409).toList();
        assertThat(winners).hasSize(1);
        assertThat(losers).hasSize(1);
        assertThat(jsonField(losers.get(0), "$.code")).isEqualTo("MEP-API-CONFLICT");
        assertThat(winners.get(0).getResponse().getHeader(HttpHeaders.ETAG)).isEqualTo("\"1\"");

        assertThat(versionInDatabase(id)).isEqualTo(1L);
        String winnerCode = jsonField(winners.get(0), "$.code");
        assertThat(codes).contains(winnerCode);
        assertThat(codeInDatabase(id)).isEqualTo(winnerCode).isNotEqualTo(codeBefore);
    }

    /**
     * Ép đúng đường {@code @Version}: một transaction của test giữ khóa dòng, hai {@code PUT} cùng {@code If-Match "0"}
     * đều qua {@code requireVersion} (đọc không bị khóa) rồi cùng kẹt ở {@code UPDATE}; khi cả hai đã kẹt thì nhả khóa.
     * Câu {@code UPDATE ... WHERE version = 0} đầu tiên thắng, câu thứ hai không còn khớp dòng nào nên
     * {@code saveAndFlush} ném {@code ObjectOptimisticLockingFailureException} và phản hồi là 409 {@code MEP-API-CONFLICT}.
     */
    @Test
    void racePastTheVersionCheckIsStillConflict() throws Exception {
        UUID id = create(TENANT_A);
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        assertThat(user).isNotNull();
        List<String> codes = List.of(uniqueCode(), uniqueCode());
        AtomicInteger next = new AtomicInteger();
        CountDownLatch rowLocked = new CountDownLatch(1);

        CompletableFuture<Void> lockHolder = CompletableFuture.runAsync(() -> asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    entityManager.find(SampleDocument.class, id, LockModeType.PESSIMISTIC_WRITE);
                    rowLocked.countDown();
                    awaitSessionsWaitingForLock(2);
                    return null;
                })));
        assertThat(rowLocked.await(10, TimeUnit.SECONDS)).isTrue();

        List<Outcome<MvcResult>> outcomes = Concurrency.runTogether(2, TIMEOUT, () -> {
            String code = codes.get(next.getAndIncrement());
            return mvc.perform(renameRequest(id, "\"0\"", code).with(authentication(user)))
                    .andReturn();
        });
        lockHolder.get(10, TimeUnit.SECONDS);

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        List<Integer> statuses = outcomes.stream()
                .map(outcome -> outcome.value().getResponse().getStatus())
                .sorted()
                .toList();
        assertThat(statuses).containsExactly(200, 409);
        assertThat(versionInDatabase(id)).isEqualTo(1L);
    }

    @Test
    void unknownIdIsNotFound() throws Exception {
        UUID unknown = UUID.randomUUID();

        mvc.perform(get(BASE + unknown))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"))
                .andExpect(jsonPath("$.detail").value("Không tìm thấy chứng từ mẫu " + unknown));

        mvc.perform(renameRequest(unknown, "\"0\"", uniqueCode()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
    }

    /** Chứng từ của tenant khác không thấy được (RLS), nên cũng là 404 chứ không phải 409 hay 403. */
    @Test
    void otherTenantDocumentIsNotFound() throws Exception {
        UUID idOfB = create(TENANT_B);

        mvc.perform(get(BASE + idOfB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(renameRequest(idOfB, "\"0\"", uniqueCode()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));

        assertThat(asTenant(
                        TENANT_B, () -> repository.findById(idOfB).orElseThrow().getVersion()))
                .isZero();
    }

    /** Quyền kiểm ở service: có {@code If-Match} đúng mà thiếu {@code tst.sample:update} vẫn là 403, dữ liệu không đổi. */
    @Test
    @WithMepUser(permissions = "tst.sample:read")
    void updateWithoutPermissionIsForbidden() throws Exception {
        UUID id = create(TENANT_A);
        String codeBefore = codeInDatabase(id);

        mvc.perform(renameRequest(id, "\"0\"", uniqueCode()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));

        assertThat(codeInDatabase(id)).isEqualTo(codeBefore);
        assertThat(versionInDatabase(id)).isZero();
    }

    /**
     * Đợi tới khi đủ {@code expected} phiên khác đang chờ khóa dòng (PostgreSQL ghi {@code wait_event_type = 'Lock'}).
     * Mọi kết nối của ứng dụng cùng role {@code mep_app} nên thấy được nhau trong {@code pg_stat_activity}.
     */
    private void awaitSessionsWaitingForLock(int expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            // pg_stat_activity chỉ chụp một lần cho cả transaction đang chạy (của lock holder). Không xóa ảnh chụp thì
            // mọi lần hỏi sau thấy y nguyên lần đầu, lúc hai PUT chưa kịp kẹt, và vòng chờ không bao giờ thấy chúng.
            jdbc.sql("select pg_stat_clear_snapshot()").query().listOfRows();
            Integer waiting = jdbc.sql("select count(*)::int from pg_stat_activity"
                            + " where datname = current_database() and wait_event_type = 'Lock'")
                    .query(Integer.class)
                    .single();
            if (waiting >= expected) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Bị ngắt khi chờ hai PUT kẹt ở khóa dòng", e);
            }
        }
        throw new AssertionError("Chưa đủ " + expected + " phiên chờ khóa dòng sau 15 giây");
    }

    private static MockHttpServletRequestBuilder renameRequest(UUID id, String ifMatch, String code) {
        return put(BASE + id)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.IF_MATCH, ifMatch)
                .content("{\"code\":\"" + code + "\"}");
    }

    private UUID create(UUID tenant) {
        return asTenant(tenant, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("1000"))))
                .requireId();
    }

    /** Một người khác đã sửa chứng từ: {@code version} tăng thêm một, mã đổi. */
    private void bumpVersion(UUID id) {
        asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    repository.findById(id).orElseThrow().rename(uniqueCode());
                    return null;
                }));
    }

    private long versionInDatabase(UUID id) {
        Long version =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow().getVersion());
        assertThat(version).isNotNull();
        return version;
    }

    private String codeInDatabase(UUID id) {
        return asTenant(TENANT_A, () -> repository.findById(id).orElseThrow().getCode());
    }

    /** Giá trị chuỗi tại {@code path} trong thân phản hồi JSON. */
    private static String jsonField(MvcResult result, String path) {
        try {
            return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), path);
        } catch (UnsupportedEncodingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String uniqueCode() {
        return "ET-" + UUID.randomUUID().toString().substring(0, 12);
    }
}
