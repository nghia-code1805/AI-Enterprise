package vn.mep.testsupport.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.logging.LoggingApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.security.LocalJwtIssuer;

/**
 * Ứng dụng đo tải ({@link PerfApplication}, M6) chạy thật: profile {@code api,worker,dev,perf} một JVM, cổng ngẫu nhiên, PostgreSQL
 * Testcontainers. Chứng minh đúng những gì kịch bản k6 ở {@code perf/k6} dựa vào: chứng từ mẫu {@code /api/test/vouchers} có mặt, quyền
 * {@code tst.voucher:*} cấp cho bốn người dùng mẫu theo cặp người lập và người duyệt khác nhau, worker của <b>cùng JVM</b> xử lý sự kiện
 * duyệt (chứng từ sang {@code POSTED}) và {@code GET /api/updates} trả thay đổi. Mọi {@code POST} mang {@code Idempotency-Key}, duyệt
 * mang {@code If-Match} là {@code ETag} của lần gửi duyệt, đúng như script k6.
 * <p>
 * <b>Cách ly với các IT khác:</b> ứng dụng đo tải chạy poller outbox của worker; trên database dùng chung nó sẽ nhặt cả sự kiện còn chờ của
 * IT khác (và migration mẫu của test "chen" vào lịch sử Flyway của database dùng chung). Vì vậy test này tạo một database riêng
 * ({@value #DATABASE}) trong cùng container (người tạo là superuser của container, cấp quyền cho ba role như
 * {@code infra/db/init/01-roles.sql}), nên không đụng gì tới database dùng chung. Chi phí: một database trống cần chạy đủ migration (vài giây)
 * và một context Spring riêng (pool 4 + 1 kết nối, đóng ở {@code @AfterAll}). Không dùng {@code @MepIntegrationTest}: lớp đó nạp
 * {@code MutableClock} và bộ đếm SQL mà ứng dụng đo tải cố ý không có.
 */
@Testcontainers(disabledWithoutDocker = true)
class PerfApplicationIT {

    static final String DATABASE = "mep_perf_it";

    private static final UUID TENANT_A = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID SALES_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID SALES_MANAGER_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");
    private static final UUID TENANT_B = UUID.fromString("0193a000-0000-7000-8000-00000000000b");
    private static final UUID ADMIN_B = UUID.fromString("0193a000-0000-7000-8000-0000000000b0");
    private static final UUID SALES_B = UUID.fromString("0193a000-0000-7000-8000-0000000000b1");

    private static final String VOUCHERS = "/api/test/vouchers";

    private static ConfigurableApplicationContext context;
    private static int port;
    private static final HttpClient HTTP =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @BeforeAll
    static void startPerfApplication() {
        createIsolatedDatabase();
        SpringApplication application = PerfApplication.builder().build();
        // Không có LoggingApplicationListener: khi context này đóng nó gọi cleanUp() của hệ thống log của cả JVM, làm
        // các IT chạy sau
        // mất cấu hình log (như GracefulShutdownIT).
        application.setListeners(application.getListeners().stream()
                .filter(listener -> !(listener instanceof LoggingApplicationListener))
                .toList());
        context = application.run(
                "--spring.profiles.active=" + PerfApplication.DEFAULT_PROFILES,
                "--server.port=0",
                "--management.server.port=0",
                "--spring.datasource.url="
                        + MepPostgres.jdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1"),
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri=" + LocalJwtIssuer.issuer(),
                "--spring.datasource.hikari.maximum-pool-size=4",
                "--spring.datasource.hikari.minimum-idle=1",
                "--mep.reporting.datasource.maximum-pool-size=1",
                // Poller nhanh hơn mặc định (3 giây) để khoảng chờ 10 giây của test còn dư trên máy chậm.
                "--mep.outbox.poll-interval=1s",
                "--spring.main.banner-mode=off");
        port = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
    }

    @AfterAll
    static void stopPerfApplication() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void voucherFlowRunsThroughApiAndWorkerAndShowsUpInTheChangeFeed() throws Exception {
        String sales = token(SALES_A, TENANT_A);
        String manager = token(SALES_MANAGER_A, TENANT_A);

        String versionBefore = JsonPath.read(get("/api/updates", sales).body(), "$.version");

        HttpResponse<String> created = post(VOUCHERS, sales, "{\"code\":\"PERF-IT\",\"amount\":\"1500000\"}", null);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.headers().firstValue("ETag")).isPresent();
        String id = JsonPath.read(created.body(), "$.id");
        assertThat((String) JsonPath.read(created.body(), "$.status")).isEqualTo("DRAFT");

        HttpResponse<String> submitted = post(VOUCHERS + "/" + id + "/submit", sales, "{}", null);
        assertThat(submitted.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(submitted.body(), "$.status")).isEqualTo("PENDING_APPROVAL");
        String etag = submitted.headers().firstValue("ETag").orElseThrow();

        // Người lập không có quyền duyệt (tst.voucher:approve chỉ cấp cho người duyệt): bị từ chối ở service, không
        // phải ở controller.
        assertThat(post(VOUCHERS + "/" + id + "/approve", sales, "{}", etag).statusCode())
                .isEqualTo(403);

        HttpResponse<String> approved = post(VOUCHERS + "/" + id + "/approve", manager, "{}", etag);
        assertThat(approved.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(approved.body(), "$.status")).isEqualTo("APPROVED");
        assertThat((String) JsonPath.read(approved.body(), "$.docNo")).startsWith("SV-");

        // Worker cùng JVM nhận sự kiện duyệt rồi ghi sổ.
        assertThat(awaitStatus(id, sales, "POSTED", Duration.ofSeconds(10)))
                .as("chứng từ chuyển POSTED trong 10 giây nhờ worker")
                .isTrue();

        HttpResponse<String> updates = get("/api/updates?since=" + versionBefore, sales);
        assertThat(updates.statusCode()).isEqualTo(200);
        assertThat((Boolean) JsonPath.read(updates.body(), "$.reset")).isFalse();
        List<String> ids = JsonPath.read(updates.body(), "$.changes[?(@.topic=='tst.sample_voucher')].ids[*]");
        assertThat(ids).contains(id);
    }

    @Test
    void secondTenantHasItsOwnMakerAndCheckerAndCannotSeeTenantAData() throws Exception {
        String salesB = token(SALES_B, TENANT_B);
        String adminB = token(ADMIN_B, TENANT_B);

        HttpResponse<String> created = post(VOUCHERS, salesB, "{\"code\":\"PERF-IT-B\",\"amount\":\"2000000\"}", null);
        assertThat(created.statusCode()).isEqualTo(201);
        String id = JsonPath.read(created.body(), "$.id");
        String etag = post(VOUCHERS + "/" + id + "/submit", salesB, "{}", null)
                .headers()
                .firstValue("ETag")
                .orElseThrow();
        assertThat(post(VOUCHERS + "/" + id + "/approve", adminB, "{}", etag).statusCode())
                .isEqualTo(200);

        // Người của tenant A không thấy chứng từ của tenant B (RLS): 404, không phải dữ liệu.
        assertThat(get(VOUCHERS + "/" + id, token(SALES_A, TENANT_A)).statusCode())
                .isEqualTo(404);
    }

    private static boolean awaitStatus(String id, String token, String status, Duration timeout) throws Exception {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            HttpResponse<String> response = get(VOUCHERS + "/" + id, token);
            if (response.statusCode() == 200 && status.equals(JsonPath.read(response.body(), "$.status"))) {
                return true;
            }
            Thread.sleep(200);
        }
        return false;
    }

    private static HttpResponse<String> get(String path, String token) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> post(String path, String token, String json, String ifMatch) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String token(UUID user, UUID tenant) {
        return LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(Instant.now(), user.toString(), tenant.toString())
                .build());
    }

    /** Tạo database riêng (nếu chưa có) và cấp quyền cho ba role giống {@code infra/db/init/01-roles.sql}. */
    private static void createIsolatedDatabase() {
        var superuser = MepPostgres.jdbcAsSuperuser();
        Boolean exists = superuser.queryForObject(
                "select exists (select from pg_database where datname = ?)", Boolean.class, DATABASE);
        if (!Boolean.TRUE.equals(exists)) {
            superuser.execute("create database " + DATABASE);
        }
        superuser.execute("grant connect, create on database " + DATABASE + " to " + MepPostgres.OWNER);
        superuser.execute(
                "grant connect on database " + DATABASE + " to " + MepPostgres.APP + ", " + MepPostgres.READONLY);
    }
}
