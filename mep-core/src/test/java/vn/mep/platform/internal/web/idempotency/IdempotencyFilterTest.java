package vn.mep.platform.internal.web.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.CurrentUser;

/**
 * {@link IdempotencyFilter} theo đúng thứ tự các bước của ADR 0014: lọc request cần khóa, kiểm khóa và kích thước body,
 * rồi trong một transaction bao request: khóa, tra, chạy chain, lưu phản hồi 2xx, commit, và chỉ sau commit mới gửi
 * body cho client. Kho lưu là mock, transaction manager là một {@link AbstractPlatformTransactionManager} nhỏ ghi lại
 * begin/commit/rollback, nên thứ tự từng bước kiểm được chính xác; hành vi trên PostgreSQL thật (advisory lock, RLS) ở
 * {@code IdempotencyIT}.
 * <p>
 * Đường "bỏ phản hồi đã đệm" (rollback-only, commit lỗi, chain ném lỗi) kiểm ở mức unit: lỗi ném từ chính lệnh commit
 * của {@code JpaTransactionManager} khó gây ra thật bằng MockMvc (lỗi ràng buộc lộ ra sớm hơn, ở lần flush khi lưu
 * khóa, xem {@code IdempotencyIT.commitFailureDiscardsBufferedHeaders}), còn ở đây gây được đúng lúc commit và so được
 * header trước/sau khi bỏ.
 */
class IdempotencyFilterTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final String KEY = "abc-123";
    private static final String KEY_HEADER = "Idempotency-Key";
    private static final String REPLAYED = "Idempotent-Replayed";
    private static final Instant NOW = Instant.parse("2026-11-24T01:00:00Z");
    private static final Duration TTL = Duration.ofHours(24);
    private static final String URI = "/api/test/sample-documents";
    private static final String BODY = "{\"code\":\"G01\"}";
    private static final String WEB_ORIGIN = "http://localhost:4200";

    /** SHA-256 của {@code "POST " + URI + "\n" + BODY}, tính ngoài Java ({@code printf … | sha256sum}). */
    private static final String FINGERPRINT = "e8a718dd1cefe5474ba8ae2646301482351df358b65e593f49e15d3156400444";

    /** SHA-256 của {@code "POST " + URI + "?draft=true\n" + BODY}. */
    private static final String FINGERPRINT_WITH_QUERY =
            "d2a6a4df9e865735870e9ebc6ba6fee28a3430384880e8121a5e4d45d8e03d68";

    private static final byte[] CREATED_BODY = "{\"id\":\"42\",\"code\":\"Ghế G01\"}".getBytes(StandardCharsets.UTF_8);

    private static JsonMapper jsonMapper;
    private static ApiProblems problems;

    /** Dấu vết theo thứ tự: begin/commit/rollback của transaction, lock/find/delete/save của kho, chain. */
    private final List<String> events = new ArrayList<>();

    private final RecordingTransactionManager transactionManager = new RecordingTransactionManager(events);
    private final IdempotencyStore store = mock(IdempotencyStore.class);

    @BeforeAll
    static void realApiProblems() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> jsonMapper = context.getBean(JsonMapper.class));
        problems = new ApiProblems(jsonMapper, new SimpleMeterRegistry());
    }

    @BeforeEach
    void signedInUserAndEmptyStore() {
        signIn(new CurrentUser(USER, TENANT, "sales.a", "sales.a", Set.of()));
        doAnswer(invocation -> events.add("lock")).when(store).lock(any(), any(), any());
        when(store.find(any(), any())).thenAnswer(invocation -> {
            events.add("find");
            return Optional.empty();
        });
        doAnswer(invocation -> events.add("delete")).when(store).delete(any());
        when(store.save(any())).thenAnswer(invocation -> {
            events.add("save");
            return invocation.getArgument(0);
        });
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getAndNonApiPostPassThrough() throws Exception {
        MockHttpServletRequest underContextPath = new MockHttpServletRequest("POST", "/api/test");
        underContextPath.setContextPath("/api");
        List<MockHttpServletRequest> requests = List.of(
                new MockHttpServletRequest("GET", URI),
                new MockHttpServletRequest("PUT", URI + "/42"),
                new MockHttpServletRequest("DELETE", URI + "/42"),
                new MockHttpServletRequest("POST", "/actuator/refresh"),
                new MockHttpServletRequest("POST", "/apix/test"),
                underContextPath);

        for (MockHttpServletRequest request : requests) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            Chain chain = new Chain((req, res) -> res.setStatus(200));

            filter().doFilter(request, response, chain);

            assertThat(chain.request)
                    .as(request.getMethod() + " " + request.getRequestURI())
                    .isSameAs(request);
            assertThat(chain.response).isSameAs(response);
        }
        assertThat(events).containsOnly("chain");
        verifyNoInteractions(store);
    }

    /**
     * Client dịch vụ không có tenant nên không ghi được bảng có RLS (lệch spec số 3 của ADR 0014): đi qua không cần khóa.
     * Request chưa xác thực cũng đi qua, để chuỗi bảo mật trả 401 như mọi nơi khác.
     */
    @Test
    void serviceClientPostPassesThroughWithoutKey() throws Exception {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new TestingAuthenticationToken("mep-integration", null, "integration.callback:write"));
        assertPassesThroughWithoutKey();

        SecurityContextHolder.clearContext();
        assertPassesThroughWithoutKey();

        verifyNoInteractions(store);
        assertThat(transactionManager.begun).isZero();
    }

    @ParameterizedTest(name = "[{index}] Idempotency-Key = <{0}>")
    @NullSource
    @MethodSource("malformedKeys")
    void missingOrMalformedKeyIsBadRequest(@Nullable String key) throws Exception {
        MockHttpServletRequest request = post(URI, BODY, key);
        Chain chain = new Chain((req, res) -> res.setStatus(201));

        MockHttpServletResponse response = perform(filter(), request, chain);

        JsonNode problem = assertProblem(response, 400, "MEP-API-IDEMPOTENCY-KEY-INVALID");
        assertThat(problem.get("errors").get(0).get("field").asString()).isEqualTo(KEY_HEADER);
        assertThat(chain.calls).isZero();
        assertThat(transactionManager.begun).isZero();
        verifyNoInteractions(store);
    }

    static Stream<String> malformedKeys() {
        return Stream.of(
                "",
                "\"\"",
                " ",
                "abc 123",
                "abc\t123",
                "abc/123",
                "abc,def",
                "khóa-1",
                "\"abc-123",
                "a".repeat(129),
                "\"" + "a".repeat(129) + "\"");
    }

    /** Hai header {@code Idempotency-Key} là mơ hồ (lấy khóa nào?), nên cũng là sai dạng. */
    @Test
    void repeatedKeyHeaderIsBadRequest() throws Exception {
        MockHttpServletRequest request = post(URI, BODY, "abc-1");
        request.addHeader(KEY_HEADER, "abc-2");
        Chain chain = new Chain((req, res) -> res.setStatus(201));

        MockHttpServletResponse response = perform(filter(), request, chain);

        assertProblem(response, 400, "MEP-API-IDEMPOTENCY-KEY-INVALID");
        assertThat(chain.calls).isZero();
        verifyNoInteractions(store);
    }

    @ParameterizedTest(name = "[{index}] <{0}> -> <{1}>")
    @MethodSource("validKeys")
    void validKeyIsUsedWithoutSurroundingQuotes(String header, String expectedKey) throws Exception {
        MockHttpServletResponse response =
                perform(filter(), post(URI, BODY, header), new Chain((req, res) -> res.setStatus(201)));

        assertThat(response.getStatus()).isEqualTo(201);
        verify(store).lock(TENANT, USER, expectedKey);
        verify(store).find(USER, expectedKey);
    }

    static Stream<Arguments> validKeys() {
        return Stream.of(
                Arguments.of("\"abc-123\"", "abc-123"),
                Arguments.of("abc-123", "abc-123"),
                Arguments.of("A.b_c:d-1", "A.b_c:d-1"),
                Arguments.of("a".repeat(128), "a".repeat(128)),
                Arguments.of("\"" + "a".repeat(128) + "\"", "a".repeat(128)));
    }

    @Test
    void oversizedBodyIsPayloadTooLargeWithoutCallingChain() throws Exception {
        IdempotencyFilter filter = filter(DataSize.ofBytes(16));

        // Content-Length đã vượt giới hạn: trả 413 ngay, không đọc body.
        MockHttpServletRequest declaredTooLarge = new MockHttpServletRequest("POST", URI) {
            @Override
            public int getContentLength() {
                return 17;
            }

            @Override
            public long getContentLengthLong() {
                return 17;
            }

            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("Không được đọc body khi Content-Length đã vượt giới hạn");
            }
        };
        declaredTooLarge.addHeader(KEY_HEADER, KEY);
        Chain chain = new Chain((req, res) -> res.setStatus(201));
        assertProblem(perform(filter, declaredTooLarge, chain), 413, "MEP-API-PAYLOAD-TOO-LARGE");

        // Không khai Content-Length (chunked) mà body thật dài hơn giới hạn: đọc tới giới hạn + 1 byte thì dừng, 413.
        MockHttpServletRequest chunkedTooLarge = chunked(new byte[17]);
        assertProblem(perform(filter, chunkedTooLarge, chain), 413, "MEP-API-PAYLOAD-TOO-LARGE");

        assertThat(chain.calls).isZero();
        assertThat(transactionManager.begun).isZero();
        verifyNoInteractions(store);

        // Đúng bằng giới hạn thì qua, chain đọc lại được đủ 16 byte.
        Chain reading = new Chain((req, res) -> {
            assertThat(req.getInputStream().readAllBytes()).hasSize(16);
            res.setStatus(201);
        });
        assertThat(perform(filter, chunked(new byte[16]), reading).getStatus()).isEqualTo(201);
        assertThat(reading.calls).isOne();
    }

    @Test
    void lockTimeoutIsInProgressConflict() throws Exception {
        doAnswer(invocation -> {
                    events.add("lock");
                    throw new CannotAcquireLockException("hết lock_timeout");
                })
                .when(store)
                .lock(TENANT, USER, KEY);
        Chain chain = new Chain((req, res) -> res.setStatus(201));

        MockHttpServletResponse response = perform(filter(), post(URI, BODY, KEY), chain);

        assertProblem(response, 409, "MEP-API-IDEMPOTENCY-IN-PROGRESS");
        assertThat(events).containsExactly("begin", "lock", "rollback");
        assertThat(chain.calls).isZero();
        verify(store, never()).save(any());
    }

    /**
     * Mở transaction hỏng (PostgreSQL dừng, pool cạn quá {@code connection-timeout}): bộ lọc ghi 503 {@code BUSY} qua
     * {@code ApiProblems} thay vì ném ngoại lệ (ném thì thoát khỏi filter, container chuyển sang {@code /error} và ra
     * 500). Không chạm kho, không chạy chain.
     */
    @Test
    void failureToOpenTransactionIsBusyServiceUnavailable() throws Exception {
        transactionManager.beginFailure = new CannotCreateTransactionException(
                "Could not open JPA EntityManager for transaction",
                new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out"));
        Chain chain = new Chain((req, res) -> res.setStatus(201));

        MockHttpServletResponse response = perform(filter(), post(URI, BODY, KEY), chain);

        JsonNode problem = assertProblem(response, 503, "MEP-API-BUSY");
        assertThat(problem.get("detail").asString()).doesNotContain("Hikari").doesNotContain("JPA");
        assertThat(events).containsExactly("begin-failed");
        assertThat(chain.calls).isZero();
        verifyNoInteractions(store);
    }

    /**
     * Phản hồi 2xx: chain đọc lại đúng body, kho lưu bản ghi sau chain và trước commit, client chỉ nhận body sau commit
     * (lúc commit phản hồi gốc chưa có byte nào). Transaction mở với propagation và isolation mặc định (REQUIRED, READ
     * COMMITTED của PostgreSQL): "khóa rồi tra" chỉ đúng khi mỗi câu lệnh thấy dữ liệu đã commit trước nó.
     */
    @Test
    void successfulResponseIsStoredOnlyAfterChainAndCommitted() throws Exception {
        MockHttpServletRequest request = post(URI, BODY, KEY);
        request.setQueryString("draft=true");
        MockHttpServletResponse response = new MockHttpServletResponse();
        List<Integer> clientBytesAtCommit = new ArrayList<>();
        transactionManager.onCommit = () -> clientBytesAtCommit.add(response.getContentAsByteArray().length);
        Chain chain = new Chain((req, res) -> {
            assertThat(new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo(BODY);
            assertThat(req.getReader().lines().collect(Collectors.joining())).isEqualTo(BODY);
            assertThat(req.getContentLengthLong()).isEqualTo(BODY.length());
            writeCreated(res);
        });

        filter().doFilter(request, response, chain);

        assertThat(events).containsExactly("begin", "lock", "find", "chain", "save", "commit");
        assertThat(clientBytesAtCommit).containsExactly(0);
        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentAsByteArray()).isEqualTo(CREATED_BODY);
        assertThat(response.getHeader(HttpHeaders.LOCATION)).isEqualTo(URI + "/42");
        assertThat(response.getHeader(HttpHeaders.ETAG)).isEqualTo("\"0\"");
        assertThat(response.getHeader(REPLAYED)).isNull();

        TransactionDefinition definition = transactionManager.lastDefinition;
        assertThat(definition).isNotNull();
        assertThat(definition.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
        assertThat(definition.getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_DEFAULT);
        assertThat(definition.isReadOnly()).isFalse();

        verify(store).lock(TENANT, USER, KEY);
        ArgumentCaptor<IdempotencyRecord> saved = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(store).save(saved.capture());
        IdempotencyRecord record = saved.getValue();
        assertThat(record.getUserId()).isEqualTo(USER);
        assertThat(record.getIdempotencyKey()).isEqualTo(KEY);
        assertThat(record.getRequestHash()).isEqualTo(FINGERPRINT_WITH_QUERY);
        assertThat(record.getRequestMethod()).isEqualTo("POST");
        assertThat(record.getRequestPath()).isEqualTo(URI + "?draft=true");
        assertThat(record.getResponseStatus()).isEqualTo(201);
        assertThat(record.getResponseContentType()).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        assertThat(record.getResponseLocation()).isEqualTo(URI + "/42");
        assertThat(record.getResponseEtag()).isEqualTo("\"0\"");
        assertThat(record.getResponseBody()).isEqualTo(CREATED_BODY);
        assertThat(record.getExpiresAt()).isEqualTo(NOW.plus(TTL));
    }

    /** Phản hồi lỗi (ở đây 403 như {@code ExceptionTranslationFilter} ghi) không được lưu, nên client thử lại được. */
    @Test
    void errorResponseIsRolledBackAndNotStored() throws Exception {
        byte[] forbidden = "{\"code\":\"MEP-API-FORBIDDEN\"}".getBytes(StandardCharsets.UTF_8);
        Chain chain = new Chain((req, res) -> {
            res.setStatus(403);
            res.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\"");
            res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            res.getOutputStream().write(forbidden);
        });

        MockHttpServletResponse response = perform(filter(), post(URI, BODY, KEY), chain);

        assertThat(events).containsExactly("begin", "lock", "find", "chain", "rollback");
        verify(store, never()).save(any());
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsByteArray()).isEqualTo(forbidden);
        assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).startsWith("Bearer");
    }

    /**
     * Controller nuốt lỗi của service rồi vẫn trả 2xx: transaction đã bị đánh dấu rollback-only nên dữ liệu không được
     * ghi. Trả phản hồi 2xx là nói dối client, nên bỏ phản hồi đã đệm và trả 500, ghi log ERROR kèm {@code traceId}.
     * Header của lần chạy hỏng ({@code ETag}, {@code Location}) bị bỏ, header CORS đặt trước bộ lọc thì giữ.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void rollbackOnlyWithSuccessStatusBecomesInternalError(CapturedOutput output) throws Exception {
        MockHttpServletRequest request = post(URI, BODY, KEY);
        request.setAttribute(TraceIds.REQUEST_ATTRIBUTE, "0123456789abcdef0123456789abcdef");
        MockHttpServletResponse response = corsResponse();
        Chain chain = new Chain((req, res) -> {
            // Như service @Transactional tham gia transaction của bộ lọc rồi ném lỗi: transaction ngoài thành
            // rollback-only.
            TransactionStatus participating = transactionManager.getTransaction(TransactionDefinition.withDefaults());
            transactionManager.rollback(participating);
            writeCreated(res);
        });

        filter().doFilter(request, response, chain);

        JsonNode problem = assertProblem(response, 500, "MEP-API-INTERNAL");
        assertThat(problem.get("traceId").asString()).isEqualTo("0123456789abcdef0123456789abcdef");
        assertThat(events).containsExactly("begin", "lock", "find", "chain", "rollback");
        verify(store, never()).save(any());
        assertDiscardedButCorsKept(response);
        assertThat(output.getOut() + output.getErr()).contains("ERROR").contains("0123456789abcdef0123456789abcdef");
    }

    /**
     * Lỗi ném từ lệnh commit (khóa lạc quan, ràng buộc lúc flush) xảy ra sau khi chain đã trả 2xx nhưng trước khi client
     * nhận gì: bỏ phản hồi đã đệm, trả thân lỗi theo bảng của {@code ApiProblems} (409 {@code CONFLICT}).
     */
    @Test
    void commitFailureWithOptimisticLockBecomesConflict() throws Exception {
        transactionManager.commitFailure = new ObjectOptimisticLockingFailureException("SampleDocument", "42");
        MockHttpServletResponse response = corsResponse();

        filter().doFilter(post(URI, BODY, KEY), response, new Chain((req, res) -> writeCreated(res)));

        assertProblem(response, 409, "MEP-API-CONFLICT");
        assertThat(events).containsExactly("begin", "lock", "find", "chain", "save", "commit-failed", "rollback");
        assertDiscardedButCorsKept(response);
    }

    /** Lưu khóa flush cả persistence context, nên ràng buộc của dữ liệu nghiệp vụ có thể vỡ ngay ở đây, trước commit. */
    @Test
    void storeFailureAfterChainDiscardsBufferedResponse() throws Exception {
        // doAnswer(...).when(...) để không gọi lại stub cũ (sẽ ghi thêm "save" vào dấu vết) lúc stub lại.
        doAnswer(invocation -> {
                    events.add("save");
                    throw new DataIntegrityViolationException("value too long for type character varying(30)");
                })
                .when(store)
                .save(any());
        MockHttpServletResponse response = corsResponse();

        filter().doFilter(post(URI, BODY, KEY), response, new Chain((req, res) -> writeCreated(res)));

        assertProblem(response, 409, "MEP-API-DATA-INTEGRITY");
        assertThat(events).containsExactly("begin", "lock", "find", "chain", "save", "rollback");
        assertDiscardedButCorsKept(response);
    }

    /** Ngoại lệ bay ra từ chain: rollback, bỏ header đã đệm, rồi ném lại nguyên ngoại lệ cho container xử lý. */
    @Test
    void chainFailureRollsBackAndIsRethrown() throws Exception {
        ServletException failure = new ServletException("xử lý hỏng");
        MockHttpServletResponse response = corsResponse();
        Chain chain = new Chain((req, res) -> {
            writeCreated(res);
            throw failure;
        });

        assertThatThrownBy(() -> filter().doFilter(post(URI, BODY, KEY), response, chain))
                .isSameAs(failure);

        assertThat(events).containsExactly("begin", "lock", "find", "chain", "rollback");
        verify(store, never()).save(any());
        assertThat(response.getHeader(HttpHeaders.ETAG)).isNull();
        assertThat(response.getHeader(HttpHeaders.LOCATION)).isNull();
        assertThat(response.getContentAsByteArray()).isEmpty();
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo(WEB_ORIGIN);
    }

    @Test
    void storedResponseIsReplayedWithoutCallingChain() throws Exception {
        storedRecord(FINGERPRINT, NOW.plusSeconds(1));
        Chain chain = new Chain((req, res) -> res.setStatus(201));

        MockHttpServletResponse response = perform(filter(), post(URI, BODY, KEY), chain);

        assertThat(chain.calls).isZero();
        assertThat(events).containsExactly("begin", "lock", "find", "rollback");
        verify(store, never()).save(any());
        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.getHeader(HttpHeaders.LOCATION)).isEqualTo(URI + "/42");
        assertThat(response.getHeader(HttpHeaders.ETAG)).isEqualTo("\"0\"");
        assertThat(response.getHeader(REPLAYED)).isEqualTo("true");
        assertThat(response.getContentAsByteArray()).isEqualTo(CREATED_BODY);
    }

    @Test
    void sameKeyWithDifferentFingerprintIsUnprocessable() throws Exception {
        storedRecord("0".repeat(64), NOW.plusSeconds(1));
        Chain chain = new Chain((req, res) -> res.setStatus(201));

        MockHttpServletResponse response = perform(filter(), post(URI, BODY, KEY), chain);

        assertProblem(response, 422, "MEP-API-IDEMPOTENCY-KEY-REUSED");
        assertThat(response.getHeader(REPLAYED)).isNull();
        assertThat(chain.calls).isZero();
        assertThat(events).containsExactly("begin", "lock", "find", "rollback");
    }

    /** Hết hạn khi {@code expiresAt ≤ now}: xóa bản cũ trong cùng transaction rồi chạy như chưa có. */
    @Test
    void expiredRecordIsDeletedAndRequestRunsAgain() throws Exception {
        storedRecord(FINGERPRINT, NOW);

        MockHttpServletResponse response =
                perform(filter(), post(URI, BODY, KEY), new Chain((req, res) -> writeCreated(res)));

        assertThat(events).containsExactly("begin", "lock", "find", "delete", "chain", "save", "commit");
        assertThat(response.getHeader(REPLAYED)).isNull();
        assertThat(response.getStatus()).isEqualTo(201);
    }

    private void assertPassesThroughWithoutKey() throws Exception {
        MockHttpServletRequest request = post(URI, BODY, null);
        MockHttpServletResponse response = new MockHttpServletResponse();
        Chain chain = new Chain((req, res) -> res.setStatus(201));

        filter().doFilter(request, response, chain);

        assertThat(chain.request).isSameAs(request);
        assertThat(response.getStatus()).isEqualTo(201);
    }

    private void storedRecord(String fingerprint, Instant expiresAt) {
        IdempotencyRecord record = new IdempotencyRecord(
                USER,
                KEY,
                fingerprint,
                "POST",
                URI,
                201,
                MediaType.APPLICATION_JSON_VALUE,
                URI + "/42",
                "\"0\"",
                CREATED_BODY,
                expiresAt);
        // doAnswer(...).when(...) để không gọi lại stub cũ (sẽ ghi thêm "find" vào dấu vết) lúc stub lại.
        doAnswer(invocation -> {
                    events.add("find");
                    return Optional.of(record);
                })
                .when(store)
                .find(USER, KEY);
    }

    /** Phản hồi như sau {@code CorsFilter}: header CORS đã đặt trước khi tới bộ lọc. */
    private static MockHttpServletResponse corsResponse() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_ORIGIN);
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ORIGIN);
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD);
        return response;
    }

    private static void assertDiscardedButCorsKept(MockHttpServletResponse response) {
        assertThat(response.getHeader(HttpHeaders.ETAG)).isNull();
        assertThat(response.getHeader(HttpHeaders.LOCATION)).isNull();
        assertThat(response.getHeader(REPLAYED)).isNull();
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo(WEB_ORIGIN);
        assertThat(response.getHeaders(HttpHeaders.VARY))
                .containsExactly(HttpHeaders.ORIGIN, HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD);
    }

    private static void writeCreated(HttpServletResponse res) throws IOException {
        res.setStatus(201);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setHeader(HttpHeaders.LOCATION, URI + "/42");
        res.setHeader(HttpHeaders.ETAG, "\"0\"");
        res.getOutputStream().write(CREATED_BODY);
    }

    private static JsonNode assertProblem(MockHttpServletResponse response, int status, String code)
            throws IOException {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(MediaType.parseMediaType(response.getContentType())).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JsonNode json = jsonMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(json.get("code").asString()).isEqualTo(code);
        assertThat(json.get("status").asInt()).isEqualTo(status);
        assertThat(json.get("errors").isArray()).isTrue();
        return json;
    }

    private static MockHttpServletRequest post(String uri, String body, @Nullable String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setCharacterEncoding(StandardCharsets.UTF_8.name());
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        if (key != null) {
            request.addHeader(KEY_HEADER, key);
        }
        return request;
    }

    /** Request không khai {@code Content-Length} (truyền theo chunk): chỉ biết độ dài khi đọc hết body. */
    private static MockHttpServletRequest chunked(byte[] body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", URI) {
            @Override
            public int getContentLength() {
                return -1;
            }

            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(body);
        request.addHeader(KEY_HEADER, KEY);
        return request;
    }

    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(user, null));
    }

    private MockHttpServletResponse perform(IdempotencyFilter filter, MockHttpServletRequest request, Chain chain)
            throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private IdempotencyFilter filter() {
        return filter(DataSize.ofMegabytes(1));
    }

    private IdempotencyFilter filter(DataSize maxRequestSize) {
        return new IdempotencyFilter(
                store,
                transactionManager,
                problems,
                new IdempotencyProperties(TTL, maxRequestSize),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** Phần việc của chain (controller và các filter sau bộ lọc). */
    @FunctionalInterface
    private interface ChainBody {
        void handle(HttpServletRequest request, HttpServletResponse response) throws IOException, ServletException;
    }

    /** Chain ghi lại request/response nhận được và số lần được gọi. */
    private final class Chain implements FilterChain {

        private final ChainBody body;
        private @Nullable ServletRequest request;
        private @Nullable ServletResponse response;
        private int calls;

        Chain(ChainBody body) {
            this.body = body;
        }

        @Override
        public void doFilter(ServletRequest request, ServletResponse response) throws IOException, ServletException {
            calls++;
            events.add("chain");
            this.request = request;
            this.response = response;
            body.handle((HttpServletRequest) request, (HttpServletResponse) response);
        }
    }

    /**
     * Transaction manager giả: một transaction trên mỗi luồng test, ghi {@code begin}, {@code commit} (hoặc
     * {@code commit-failed}) và {@code rollback} vào dấu vết. Transaction tham gia (propagation REQUIRED khi đã có
     * transaction) rollback thì đánh dấu transaction ngoài rollback-only, như {@code JpaTransactionManager}.
     */
    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private static final long serialVersionUID = 1L;

        private final transient List<String> events;
        private final transient FakeTransaction transaction = new FakeTransaction();
        private transient @Nullable RuntimeException beginFailure;
        private transient @Nullable RuntimeException commitFailure;
        private transient Runnable onCommit = () -> {};
        private transient @Nullable TransactionDefinition lastDefinition;
        private int begun;

        RecordingTransactionManager(List<String> events) {
            this.events = events;
        }

        @Override
        protected Object doGetTransaction() {
            return transaction;
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return ((FakeTransaction) transaction).active;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            RuntimeException failure = beginFailure;
            if (failure != null) {
                events.add("begin-failed");
                throw failure;
            }
            FakeTransaction fake = (FakeTransaction) transaction;
            fake.active = true;
            fake.rollbackOnly = false;
            lastDefinition = definition;
            begun++;
            events.add("begin");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            onCommit.run();
            RuntimeException failure = commitFailure;
            if (failure != null) {
                events.add("commit-failed");
                throw failure;
            }
            events.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            events.add("rollback");
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            ((FakeTransaction) status.getTransaction()).rollbackOnly = true;
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            ((FakeTransaction) transaction).active = false;
        }
    }

    /** Trạng thái của transaction giả; {@code rollbackOnly} là cờ rollback-only toàn cục mà transaction tham gia đặt. */
    private static final class FakeTransaction implements SmartTransactionObject {

        private boolean active;
        private boolean rollbackOnly;

        @Override
        public boolean isRollbackOnly() {
            return rollbackOnly;
        }

        @Override
        public void flush() {}
    }
}
