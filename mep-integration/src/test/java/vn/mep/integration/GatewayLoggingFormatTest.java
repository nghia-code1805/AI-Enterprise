package vn.mep.integration;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.util.ContextInitializer;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Định dạng log console của gateway (M6, ADR 0019) theo profile, cùng cách kiểm với lõi ({@code LoggingFormatTest} ở mep-core):
 * khởi động một ứng dụng rỗng để Spring Boot dựng lại cấu hình log từ {@code application.yml} và {@code application-dev.yml} thật.
 * Production: JSON một dòng theo ECS có {@code service.name} = {@code mep-integration} và mọi khóa MDC (gồm {@code traceId} do
 * tracer ghi) thành trường; profile {@code dev}: văn bản thường với {@code traceId} ở mẫu tương quan. Cấu hình log là trạng thái
 * toàn cục của JVM: test dựng lại cấu hình mặc định của logback khi xong (xem {@code restoreLoggingState}).
 */
@ExtendWith(OutputCaptureExtension.class)
class GatewayLoggingFormatTest {

    private static final String TRACE_ID = "0123456789abcdef0123456789abcdef";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Thuộc tính hệ thống mà {@code LoggingSystemProperties} của Spring Boot đặt từ cấu hình log. */
    private static final Pattern BOOT_LOGGING_PROPERTY = Pattern.compile(
            "PID|LOGGED_APPLICATION_NAME|(CONSOLE|FILE)_LOG_.*|LOG_(FILE|PATH|LEVEL_PATTERN|DATEFORMAT_PATTERN"
                    + "|CORRELATION_PATTERN|EXCEPTION_CONVERSION_WORD)|LOG_FILE_.*|ROLLING_FILE_NAME_PATTERN");

    private final Properties originalSystemProperties = new Properties();
    private ConfigurableApplicationContext context;

    @BeforeEach
    void startFromACleanLoggingState() throws Exception {
        // Một context Spring khác còn mở trong cùng JVM (cache của test context) làm Boot coi hệ thống log "đã khởi
        // tạo" và bỏ qua
        // lần dựng lại cấu hình: không reset thì test dev có thể đọc cấu hình JSON của context kia (hoặc ngược lại) mà
        // vẫn xanh vô nghĩa.
        resetLogback();
        // Test khác trong cùng JVM khởi động Spring Boot cũng để lại các thuộc tính hệ thống của hệ thống log (như
        // CONSOLE_LOG_STRUCTURED_FORMAT=ecs); Boot không gỡ chúng khi định dạng bị đặt thành chuỗi rỗng, nên bắt đầu từ
        // trạng thái sạch.
        System.getProperties()
                .keySet()
                .removeIf(key -> key instanceof String name
                        && BOOT_LOGGING_PROPERTY.matcher(name).matches());
        originalSystemProperties.putAll(System.getProperties());
    }

    /**
     * Trả cấu hình log của JVM về mặc định của logback. Spring Boot dựng lại logback khi khởi động (reset bối cảnh, dừng appender
     * cũ, tạo appender mới theo {@code application.yml}) nên không thể "gắn lại" appender cũ: chúng đã bị dừng và các test sau
     * trong cùng JVM (như test đọc {@code CapturedOutput}) sẽ không thấy dòng nào. Reset rồi chạy tự cấu hình mặc định của
     * logback (không có {@code logback.xml} nên là console mặc định) cho mọi thứ còn lại một cấu hình đã khởi động, không phụ
     * thuộc thứ tự chạy test. Cũng trả lại các thuộc tính hệ thống mà Boot đặt ({@code CONSOLE_LOG_STRUCTURED_FORMAT}…).
     */
    @AfterEach
    void restoreLoggingState() throws Exception {
        MDC.clear();
        if (context != null) {
            context.close();
        }
        resetLogback();
        Properties current = System.getProperties();
        current.keySet().removeIf(key -> !originalSystemProperties.containsKey(key));
        originalSystemProperties.forEach(current::put);
    }

    private static void resetLogback() throws Exception {
        LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
        loggerContext.reset();
        new ContextInitializer(loggerContext).autoConfig();
    }

    @Test
    void productionWritesOneLineJsonWithServiceNameAndMdcFields(CapturedOutput output) {
        context = start();

        String line = logLine(output, "dòng thử gateway production");
        assertThat(line).startsWith("{").endsWith("}");
        JsonNode json = JSON.readTree(line);
        assertThat(json.path("service").path("name").asString()).isEqualTo("mep-integration");
        assertThat(json.path("message").asString()).isEqualTo("dòng thử gateway production");
        assertThat(json.path("traceId").asString()).isEqualTo(TRACE_ID);
    }

    @Test
    void devWritesPlainTextWithTraceId(CapturedOutput output) {
        context = start("dev");

        String line = logLine(output, "dòng thử gateway dev");
        assertThat(line).doesNotStartWith("{");
        assertThat(line).contains("dòng thử gateway dev").contains("[" + TRACE_ID + ",");
    }

    private ConfigurableApplicationContext start(String... profiles) {
        ConfigurableApplicationContext started = new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .profiles(profiles)
                .properties("spring.main.banner-mode=off")
                .run();
        MDC.put("traceId", TRACE_ID);
        return started;
    }

    private static String logLine(CapturedOutput output, String message) {
        LoggerFactory.getLogger(GatewayLoggingFormatTest.class).info(message);
        List<String> lines = (output.getOut() + output.getErr())
                .lines()
                .filter(text -> text.contains(message))
                .toList();
        assertThat(lines).as("dòng log %s", message).hasSize(1);
        return lines.getFirst();
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {}
}
