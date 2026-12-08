package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepWebServerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.security.LocalJwtIssuer;
import vn.mep.testsupport.web.ApiRequests;
import vn.mep.testsupport.web.MdcRecordingFilter;
import vn.mep.testsupport.web.TraceProbeController;

/**
 * {@code traceId} đi nhất quán qua mọi nơi của một request khi bật tracing (M6, ADR 0019), trên máy chủ thật vì observation
 * filter của Spring Boot (nơi mở span) không chạy ở MockMvc. Một request mang đúng một id ở: thân {@code ProblemDetail}, MDC
 * của dòng log trong request, {@code plt.audit_log.trace_id} và {@code plt.outbox_event.trace_id}.
 * <p>
 * {@code traceparent} hợp lệ thì id đó được dùng (kể cả khi cờ sampled là 0: id vẫn lan truyền và vẫn vào log); sai độ dài,
 * toàn số 0 hay không phải hex thì bị bỏ qua và sinh id mới, không lỗi. Chuỗi bảo mật (401) và lần chuyển {@code /error} của
 * container mang cùng id với request gốc, và MDC của luồng Tomcat không rò sang request sau.
 * <p>
 * Mọi request đi qua HTTP thật tới {@code @LocalServerPort} bằng token ký tay của {@link LocalJwtIssuer}.
 */
@MepWebServerIntegrationTest
class TraceIdPropagationIT {

    private static final String TRACE_ID_PATTERN = "^[0-9a-f]{32}$";
    private static final String PROBE = TraceProbeController.BASE_PATH;
    private static final String SPAN_ID = "b7ad6b7169203331";

    @LocalServerPort
    int port;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MdcRecordingFilter recorder;

    private final HttpClient http =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger rootLogger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final UUID tenant = TenantFixtures.newTenant();
    private final UUID user = UUID.randomUUID();

    @BeforeEach
    void startCapture() {
        recorder.clear();
        logs.start();
        rootLogger.addAppender(logs);
    }

    @AfterEach
    void stopCapture() {
        rootLogger.detachAppender(logs);
        logs.stop();
    }

    // (a) request thường

    @Test
    void plainRequestCarriesOneTraceIdEverywhere() throws Exception {
        Written written = write(null);

        assertThat(written.mdcTraceId()).matches(TRACE_ID_PATTERN);
        assertThat(written.requestTraceId()).isEqualTo(written.mdcTraceId());
        assertThat(logMdcTraceId(written.marker())).isEqualTo(written.mdcTraceId());
        assertThat(auditTraceId(written.entityId())).isEqualTo(written.mdcTraceId());
        assertThat(outboxTraceId(written.eventId())).isEqualTo(written.mdcTraceId());
    }

    @Test
    void problemDetailTraceIdEqualsTheMdcOfTheLogLines() throws Exception {
        String marker = marker();

        HttpResponse<String> response = get(PROBE + "/fail?marker=" + marker, null);

        assertThat(response.statusCode()).isEqualTo(500);
        String problemTraceId = JsonPath.read(response.body(), "$.traceId");
        assertThat(problemTraceId).matches(TRACE_ID_PATTERN);
        assertThat(logMdcTraceId(marker)).isEqualTo(problemTraceId);
        ILoggingEvent error = logs.list.stream()
                .filter(event -> event.getLevel().toString().equals("ERROR"))
                .filter(event -> event.getFormattedMessage().contains("lỗi thử " + marker)
                        || event.getFormattedMessage().contains(problemTraceId))
                .findFirst()
                .orElseThrow();
        assertThat(error.getMDCPropertyMap()).containsEntry("traceId", problemTraceId);
        assertThat(error.getFormattedMessage()).contains("traceId=" + problemTraceId);
    }

    @Test
    void notFoundProblemDetailCarriesAFreshTraceIdPerRequest() throws Exception {
        HttpResponse<String> first = get(PROBE + "/khong-co", null);
        HttpResponse<String> second = get(PROBE + "/khong-co", null);

        assertThat(first.statusCode()).isEqualTo(404);
        String firstId = JsonPath.read(first.body(), "$.traceId");
        String secondId = JsonPath.read(second.body(), "$.traceId");
        assertThat(firstId).matches(TRACE_ID_PATTERN);
        assertThat(secondId).matches(TRACE_ID_PATTERN).isNotEqualTo(firstId);
    }

    // (b) traceparent hợp lệ (kể cả cờ sampled = 0: id vẫn lan truyền)

    @ParameterizedTest(name = "traceparent cờ {0}")
    @MethodSource("validFlags")
    void validTraceparentIsUsedEverywhere(String flags) throws Exception {
        String traceId = randomTraceId();
        String traceparent = "00-" + traceId + "-" + SPAN_ID + "-" + flags;

        Written written = write(traceparent);
        assertThat(written.mdcTraceId()).isEqualTo(traceId);
        assertThat(written.requestTraceId()).isEqualTo(traceId);
        assertThat(logMdcTraceId(written.marker())).isEqualTo(traceId);
        assertThat(auditTraceId(written.entityId())).isEqualTo(traceId);
        assertThat(outboxTraceId(written.eventId())).isEqualTo(traceId);

        HttpResponse<String> notFound = get(PROBE + "/khong-co", traceparent);
        assertThat(notFound.statusCode()).isEqualTo(404);
        assertThat(JsonPath.<String>read(notFound.body(), "$.traceId")).isEqualTo(traceId);

        String marker = marker();
        HttpResponse<String> failed = get(PROBE + "/fail?marker=" + marker, traceparent);
        assertThat(failed.statusCode()).isEqualTo(500);
        assertThat(JsonPath.<String>read(failed.body(), "$.traceId")).isEqualTo(traceId);
        assertThat(logMdcTraceId(marker)).isEqualTo(traceId);
    }

    static Stream<String> validFlags() {
        return Stream.of("01", "00", "03");
    }

    // (c) traceparent sai: bị bỏ qua

    @ParameterizedTest(name = "traceparent sai: {0}")
    @MethodSource("badTraceparents")
    void invalidTraceparentIsIgnored(String description, String traceparent) throws Exception {
        Written written = write(traceparent);

        assertThat(written.mdcTraceId()).matches(TRACE_ID_PATTERN).isNotEqualTo("0".repeat(32));
        assertThat(traceparent).doesNotContain(written.mdcTraceId());
        assertThat(written.requestTraceId()).isEqualTo(written.mdcTraceId());
        assertThat(auditTraceId(written.entityId())).isEqualTo(written.mdcTraceId());
        assertThat(outboxTraceId(written.eventId())).isEqualTo(written.mdcTraceId());

        HttpResponse<String> notFound = get(PROBE + "/khong-co", traceparent);
        assertThat(notFound.statusCode()).isEqualTo(404);
        assertThat(JsonPath.<String>read(notFound.body(), "$.traceId")).matches(TRACE_ID_PATTERN);
    }

    static Stream<Arguments> badTraceparents() {
        return Stream.of(
                Arguments.of("độ dài sai", "00-abc123-" + SPAN_ID + "-01"),
                Arguments.of("trace id toàn số 0", "00-" + "0".repeat(32) + "-" + SPAN_ID + "-01"),
                Arguments.of("không phải hex", "00-" + "zz".repeat(16) + "-" + SPAN_ID + "-01"),
                Arguments.of("hex hoa", "00-" + "AB".repeat(16) + "-" + SPAN_ID + "-01"),
                Arguments.of("không có dấu gạch", "khong-phai-traceparent"));
    }

    /** Chỉ nhận W3C: header B3 của client bị bỏ qua, id mới được sinh (không lấy id của B3). */
    @Test
    void b3HeadersAreIgnored() throws Exception {
        String b3TraceId = randomTraceId();
        Written multi = write(
                null,
                Map.of(
                        "X-B3-TraceId", b3TraceId,
                        "X-B3-SpanId", SPAN_ID,
                        "X-B3-Sampled", "1"));
        Written single = write(null, Map.of("b3", b3TraceId + "-" + SPAN_ID + "-1"));

        assertThat(multi.mdcTraceId()).matches(TRACE_ID_PATTERN).isNotEqualTo(b3TraceId);
        assertThat(single.mdcTraceId()).matches(TRACE_ID_PATTERN).isNotEqualTo(b3TraceId);
        assertThat(auditTraceId(multi.entityId())).isEqualTo(multi.mdcTraceId());
    }

    // (d) 401 của chuỗi bảo mật và lần chuyển /error

    @Test
    void unauthorizedResponseCarriesTraceId() throws Exception {
        HttpResponse<String> plain = rawGet("/api/me", null, null);
        assertThat(plain.statusCode()).isEqualTo(401);
        assertThat(JsonPath.<String>read(plain.body(), "$.code")).isEqualTo("MEP-API-UNAUTHENTICATED");
        assertThat(JsonPath.<String>read(plain.body(), "$.traceId")).matches(TRACE_ID_PATTERN);

        String traceId = randomTraceId();
        HttpResponse<String> withParent = rawGet("/api/me", null, "00-" + traceId + "-" + SPAN_ID + "-01");
        assertThat(withParent.statusCode()).isEqualTo(401);
        assertThat(JsonPath.<String>read(withParent.body(), "$.traceId")).isEqualTo(traceId);

        HttpResponse<String> badToken = rawGet("/api/me", "khong.phai.jwt", "00-" + traceId + "-" + SPAN_ID + "-00");
        assertThat(badToken.statusCode()).isEqualTo(401);
        assertThat(JsonPath.<String>read(badToken.body(), "$.traceId")).isEqualTo(traceId);
    }

    @Test
    void errorDispatchKeepsTheTraceIdOfTheOriginalRequest() throws Exception {
        String traceId = randomTraceId();
        String marker = marker();

        HttpResponse<String> response =
                get(PROBE + "/send-error?marker=" + marker, "00-" + traceId + "-" + SPAN_ID + "-01");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(response.body(), "$.traceId")).isEqualTo(traceId);
        assertThat(logMdcTraceId(marker)).isEqualTo(traceId);

        // Không có traceparent: id của lần chuyển /error vẫn là id của request gốc (id ở log của lần xử lý đầu).
        String plainMarker = marker();
        HttpResponse<String> plain = get(PROBE + "/send-error?marker=" + plainMarker, null);
        assertThat(plain.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(plain.body(), "$.traceId")).isEqualTo(logMdcTraceId(plainMarker));
    }

    // (e) không rò MDC giữa các request trên cùng luồng

    @Test
    void mdcDoesNotLeakBetweenRequestsOnTheSameThread() throws Exception {
        int requests = 0;
        for (int i = 0; i < 6; i++) {
            write(i % 2 == 0 ? "00-" + randomTraceId() + "-" + SPAN_ID + "-01" : null);
            get(PROBE + "/khong-co", null);
            get(PROBE + "/fail?marker=" + marker(), null);
            get(PROBE + "/send-error?marker=" + marker(), null);
            rawGet("/api/me", null, null);
            requests += 5;
        }

        List<MdcRecordingFilter.Pass> passes = recorder.passes();
        assertThat(passes).hasSizeGreaterThanOrEqualTo(requests);
        assertThat(passes).allSatisfy(pass -> {
            assertThat(pass.mdcOnEntry())
                    .as("MDC lúc vào, luồng %s, %s", pass.thread(), pass.path())
                    .isNull();
            assertThat(pass.mdcOnExit())
                    .as("MDC lúc ra, luồng %s, %s", pass.thread(), pass.path())
                    .isNull();
        });
        Set<String> threads = new HashSet<>();
        passes.forEach(pass -> threads.add(pass.thread()));
        assertThat(threads.size())
                .as("ít nhất một luồng phải phục vụ nhiều request thì phép thử mới có nghĩa")
                .isLessThan(passes.size());
    }

    // ---- công cụ ----

    private record Written(
            String marker,
            UUID entityId,
            UUID eventId,
            @Nullable String mdcTraceId,
            String requestTraceId) {}

    /** {@code POST} probe ghi thực thể, sự kiện và log; trả id đã ghi cùng {@code traceId} service thấy trong MDC. */
    private Written write(@Nullable String traceparent) throws Exception {
        return write(traceparent, Map.of());
    }

    private Written write(@Nullable String traceparent, Map<String, String> extraHeaders) throws Exception {
        String marker = marker();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url(PROBE + "?marker=" + marker)))
                .header("Authorization", "Bearer " + token())
                .header("Content-Type", "application/json")
                .header(ApiRequests.IDEMPOTENCY_KEY, ApiRequests.newIdempotencyKey())
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
        if (traceparent != null) {
            request.header("traceparent", traceparent);
        }
        extraHeaders.forEach(request::header);
        HttpResponse<String> response = send(request.build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return new Written(
                marker,
                UUID.fromString(JsonPath.read(response.body(), "$.entityId")),
                UUID.fromString(JsonPath.read(response.body(), "$.eventId")),
                JsonPath.read(response.body(), "$.mdcTraceId"),
                JsonPath.read(response.body(), "$.requestTraceId"));
    }

    private HttpResponse<String> get(String path, @Nullable String traceparent) throws Exception {
        return rawGet(path, token(), traceparent);
    }

    private HttpResponse<String> rawGet(String path, @Nullable String token, @Nullable String traceparent)
            throws Exception {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create(url(path))).GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (traceparent != null) {
            request.header("traceparent", traceparent);
        }
        return send(request.build());
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private String token() {
        return LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(clock.instant(), user.toString(), tenant.toString())
                .build());
    }

    /** MDC {@code traceId} của dòng log "Trace probe … {marker}" (ghi trong request). */
    private @Nullable String logMdcTraceId(String marker) {
        List<ILoggingEvent> events = logs.list.stream()
                .filter(event -> event.getFormattedMessage().startsWith("Trace probe")
                        && event.getFormattedMessage().endsWith(marker))
                .toList();
        assertThat(events).as("dòng log của probe %s", marker).hasSize(1);
        return events.getFirst().getMDCPropertyMap().get("traceId");
    }

    private @Nullable String auditTraceId(UUID entityId) {
        return inTenant(() -> jdbc.sql("select trace_id from plt.audit_log where entity_id = :id")
                .param("id", entityId)
                .query(String.class)
                .single());
    }

    private @Nullable String outboxTraceId(UUID eventId) {
        return inTenant(() -> jdbc.sql("select trace_id from plt.outbox_event where id = :id")
                .param("id", eventId)
                .query(String.class)
                .single());
    }

    private <T> T inTenant(Supplier<T> query) {
        return TenantContext.callAs(tenant, user, () -> tx.execute(status -> query.get()));
    }

    private static String marker() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String randomTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
