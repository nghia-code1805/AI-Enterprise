package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.swagger.v3.oas.annotations.Hidden;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.context.logging.LoggingApplicationListener;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.MepApplication;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepWebServerContextInitializer;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.security.LocalJwtIssuer;

/**
 * Tắt êm (M6, {@code server.shutdown=graceful}, {@code spring.lifecycle.timeout-per-shutdown-phase}): khởi động ứng dụng thật
 * (profile {@code api,worker}, cổng ngẫu nhiên) bằng {@link SpringApplicationBuilder} rồi đóng context từ luồng khác khi vẫn còn việc
 * đang chạy. Cần một context riêng ngoài context dùng chung vì test đóng chính context của nó.
 * <ul>
 *   <li><b>Request:</b> một request đồng bộ đang chạy ({@code /api/test/slow}, chờ chốt) vẫn hoàn tất 200 sau khi việc tắt đã bắt đầu, còn kết
 *       nối mới bị từ chối (máy chủ đã đóng cổng nhận);</li>
 *   <li><b>Job của worker:</b> một việc {@code @Scheduled} đang chạy được chờ xong (không bị ngắt) rồi context mới đóng xong
 *       (chờ ở bước hủy scheduler: {@code spring.task.scheduling.shutdown.await-termination-period}, {@code application-worker.yml};
 *       pha dừng của lifecycle không chờ job vì {@code await-termination=true} khiến {@code stop(callback)} gọi callback ngay); trong lúc job chưa xong,
 *       {@code close()} chưa trả về.</li>
 * </ul>
 * Đồng bộ bằng chốt ({@link CountDownLatch}) chứ không bằng thời gian ngủ: request và job chỉ ra khi test thả chốt; "việc tắt đã bắt
 * đầu" được nhận ra bằng chính hiện tượng cần kiểm (kết nối mới bị từ chối). Hai khoảng chờ có thời hạn trên (10 giây để thấy
 * kết nối bị từ chối, 2 giây để thấy {@code close()} còn kẹt vì job) là ngưỡng an toàn, không phải thời gian khớp từng giây.
 * <p>
 * Lớp test gắn {@code @MepIntegrationTest} chỉ để database dùng chung được migrate trước (context mặc định dùng chung, không thêm context; nếu
 * ứng dụng thật migrate trước thì migration mẫu của test sẽ "chen" vào sau và làm các IT khác hỏng kiểm hợp lệ Flyway). Dùng cùng PostgreSQL Testcontainers và bộ khởi tạo thuộc tính ({@link MepWebServerContextInitializer}) như các IT chạy máy chủ thật;
 * thuộc tính truyền bằng tham số dòng lệnh (ưu tiên cao nhất) để thắng {@code application-worker.yml}. Test thật không quét
 * lớp trong {@code test-classes} ({@link TestClassesExcludeFilter}): cả lớp mẫu {@code @TestComponent} lẫn các {@code @Configuration}
 * lồng trong test khác, vì ứng dụng thật chỉ có code của {@code src/main}; các bean thăm dò của test này nạp tường minh.
 * Entity mẫu của test nằm trong {@code vn.mep} nên vẫn được quét (Hibernate không kiểm bảng mẫu: {@code ddl-auto=none}).
 */
@MepIntegrationTest
class GracefulShutdownIT {

    private static final Duration SAFETY_TIMEOUT = Duration.ofSeconds(30);

    private ConfigurableApplicationContext context;

    @AfterEach
    void closeIfStillOpen() {
        Probes.releaseAll();
        if (context != null) {
            context.close();
        }
    }

    @Test
    void inFlightRequestAndRunningJobFinishBeforeTheApplicationStops() throws Exception {
        Probes.reset();
        context = startApplication();
        int port = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        // Một việc của worker đang chạy và một request đang chờ, cả hai chỉ xong khi test thả chốt.
        assertThat(Probes.JOB_STARTED.await(SAFETY_TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                .as("job thử của worker đã bắt đầu")
                .isTrue();
        CompletableFuture<HttpResponse<String>> inFlight = http.sendAsync(
                        request(port, "/api/test/slow"), HttpResponse.BodyHandlers.ofString())
                .toCompletableFuture();
        assertThat(Probes.REQUEST_ENTERED.await(SAFETY_TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                .as("request đã vào handler")
                .isTrue();

        // Bắt đầu tắt từ luồng khác (close() chặn tới khi tắt xong).
        ConfigurableApplicationContext closing = context;
        CompletableFuture<Void> closed = CompletableFuture.runAsync(closing::close);

        // Việc tắt đã bắt đầu khi cổng ngừng nhận kết nối mới.
        awaitConnectionRefused(port);
        assertThatThrownBy(() -> http.send(request(port, "/api/test/slow"), HttpResponse.BodyHandlers.ofString()))
                .as("kết nối mới sau khi bắt đầu tắt")
                .isInstanceOf(ConnectException.class);
        assertThat(inFlight.isDone()).as("request đang chạy chưa bị cắt").isFalse();
        assertThat(closed.isDone()).as("close() chờ request đang chạy").isFalse();

        // Thả request: nó hoàn tất 200 chứ không bị cắt.
        Probes.REQUEST_RELEASE.countDown();
        HttpResponse<String> response = inFlight.get(SAFETY_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("xong");

        // Job vẫn chạy: close() phải còn kẹt ở bước chờ job, không trả về trong lúc job chưa xong.
        assertThatThrownBy(() -> closed.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
        assertThat(Probes.JOB_FINISHED.get()).isFalse();
        assertThat(Probes.JOB_INTERRUPTED.get())
                .as("job không bị ngắt giữa chừng")
                .isFalse();

        // Thả job: nó xong, rồi mới đóng xong.
        Probes.JOB_RELEASE.countDown();
        closed.get(SAFETY_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        assertThat(Probes.JOB_FINISHED.get()).as("job chạy xong trước khi tắt").isTrue();
        assertThat(Probes.JOB_INTERRUPTED.get()).isFalse();
        context = null;
    }

    private static ConfigurableApplicationContext startApplication() {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(MepApplication.class, Probes.class)
                .initializers(
                        new MepWebServerContextInitializer(),
                        applicationContext -> applicationContext
                                .getBeanFactory()
                                .registerSingleton("testClassesExcludeFilter", new TestClassesExcludeFilter()));
        SpringApplication application = builder.build();
        // Không có LoggingApplicationListener: khi context này đóng nó gọi cleanUp() của hệ thống log của cả JVM, làm
        // các IT chạy sau mất cấu
        // hình log JSON (StructuredLoggingIT). Ứng dụng thử dùng nguyên cấu hình log đang có.
        application.setListeners(application.getListeners().stream()
                .filter(listener -> !(listener instanceof LoggingApplicationListener))
                .toList());
        return application.run(
                "--spring.profiles.active=api,worker",
                "--server.port=0",
                "--management.server.port=0",
                // Không chạy Flyway: database dùng chung đã được context mẫu của @MepIntegrationTest (bên dưới) migrate
                // cả migration
                // main lẫn migration mẫu (schema tst). Ứng dụng thật chỉ có migration main nên tự migrate sẽ lệch lịch
                // sử với các IT khác.
                "--spring.flyway.enabled=false",
                "--spring.jpa.hibernate.ddl-auto=none",
                "--mep.security.user-clients=mep-web,mep-dev-cli",
                // "-" là Scheduled.CRON_DISABLED: bốn job dọn không chạy, nên không đụng database dùng chung và không
                // giữ dòng ShedLock.
                "--mep.jobs.idempotency-purge.cron=-",
                "--mep.jobs.change-feed-purge.cron=-",
                "--mep.jobs.outbox-purge.cron=-",
                "--mep.jobs.job-run-purge.cron=-",
                "--mep.jobs.tenant-provisioning.cron=-",
                "--mep.jobs.account-provisioning.cron=-",
                "--mep.jobs.integration-dispatch.cron=-",
                "--mep.jobs.integration-results.cron=-",
                "--spring.main.banner-mode=off");
    }

    private static HttpRequest request(int port, String path) {
        String token = LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(
                        Instant.now(),
                        UUID.randomUUID().toString(),
                        TenantFixtures.newTenant().toString())
                .build());
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
    }

    /** Chờ (tối đa 10 giây) tới khi cổng từ chối kết nối mới: dấu hiệu máy chủ đã vào giai đoạn tắt êm. */
    private static void awaitConnectionRefused(int port) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress("localhost", port), 500);
            } catch (ConnectException refused) {
                return;
            } catch (IOException other) {
                // Hết thời gian chờ nối hay lỗi mạng khác: thử lại tới hạn chót.
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Cổng " + port + " vẫn nhận kết nối mới sau 10 giây kể từ lúc đóng context");
    }

    /** Ứng dụng thật chỉ có code của {@code src/main}: loại mọi lớp nằm trong {@code test-classes} khỏi bước quét thành phần. */
    static final class TestClassesExcludeFilter extends TypeExcludeFilter {

        @Override
        public boolean match(MetadataReader metadataReader, MetadataReaderFactory metadataReaderFactory)
                throws IOException {
            return metadataReader.getResource().getURL().toString().contains("/test-classes/");
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof TestClassesExcludeFilter;
        }

        @Override
        public int hashCode() {
            return TestClassesExcludeFilter.class.hashCode();
        }
    }

    /** Bean thăm dò của test này, nạp tường minh vào ứng dụng thật. */
    @TestConfiguration(proxyBeanMethods = false)
    @Import({Probes.SlowController.class, Probes.SlowJob.class})
    static class Probes {

        static volatile CountDownLatch REQUEST_ENTERED = new CountDownLatch(1);
        static volatile CountDownLatch REQUEST_RELEASE = new CountDownLatch(1);
        static volatile CountDownLatch JOB_STARTED = new CountDownLatch(1);
        static volatile CountDownLatch JOB_RELEASE = new CountDownLatch(1);
        static final AtomicBoolean JOB_FINISHED = new AtomicBoolean();
        static final AtomicBoolean JOB_INTERRUPTED = new AtomicBoolean();

        /**
         * Gỡ poller outbox khỏi ứng dụng thử: nó chạy ngay lúc khởi động trên database dùng chung và, không có handler nào, đánh dấu
         * xong mọi sự kiện còn tồn của các IT khác. Tắt êm không cần nó.
         */
        @Bean
        static BeanFactoryPostProcessor withoutOutboxPoller() {
            return beanFactory -> {
                BeanDefinitionRegistry registry = (BeanDefinitionRegistry) beanFactory;
                if (registry.containsBeanDefinition("outboxPoller")) {
                    registry.removeBeanDefinition("outboxPoller");
                }
            };
        }

        static void reset() {
            REQUEST_ENTERED = new CountDownLatch(1);
            REQUEST_RELEASE = new CountDownLatch(1);
            JOB_STARTED = new CountDownLatch(1);
            JOB_RELEASE = new CountDownLatch(1);
            JOB_FINISHED.set(false);
            JOB_INTERRUPTED.set(false);
        }

        /** Thả mọi chốt để test lỗi giữa chừng không treo luồng của máy chủ hay của scheduler. */
        static void releaseAll() {
            REQUEST_RELEASE.countDown();
            JOB_RELEASE.countDown();
        }

        /** Endpoint đồng bộ chậm: vào thì báo, rồi chờ chốt (tối đa 30 giây). */
        @RestController
        @Profile("api")
        @Hidden
        static class SlowController {

            @GetMapping("/api/test/slow")
            String slow() throws InterruptedException {
                REQUEST_ENTERED.countDown();
                REQUEST_RELEASE.await(SAFETY_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                return "xong";
            }
        }

        /** Việc theo lịch của worker chạy ngay lúc khởi động một lần, kẹt cho tới khi test thả chốt. */
        @Component
        @Profile("worker")
        static class SlowJob {

            @Scheduled(initialDelay = 0, fixedDelay = 3_600_000)
            void run() {
                JOB_STARTED.countDown();
                try {
                    JOB_RELEASE.await(SAFETY_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                    JOB_FINISHED.set(true);
                } catch (InterruptedException interrupted) {
                    JOB_INTERRUPTED.set(true);
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
