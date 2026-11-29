package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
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
 * Định dạng log console theo profile (M6, ADR 0019), kiểm trên chính {@code application.yml} và {@code application-dev.yml} của
 * lõi: khởi động một ứng dụng rỗng (không web, không database) để Spring Boot dựng lại cấu hình log như khi chạy thật, rồi đọc
 * dòng log ra console.
 * <ul>
 *   <li>không profile {@code dev} (production): JSON một dòng, MDC thành trường;</li>
 *   <li>profile {@code dev}: văn bản thường, {@code traceId} nằm trong mẫu tương quan, không có JSON.</li>
 * </ul>
 * Cấu hình log của JVM là trạng thái toàn cục: test trả lại các appender và mức log ban đầu của logger gốc khi xong.
 */
@ExtendWith(OutputCaptureExtension.class)
class LoggingFormatTest {

    private static final String TRACE_ID = "0123456789abcdef0123456789abcdef";
    private static final String TENANT_ID = "0193a000-0000-7000-8000-00000000000a";
    private static final String USER_ID = "0193a000-0000-7000-8000-0000000000a1";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final List<Appender<ILoggingEvent>> originalAppenders = new ArrayList<>();
    private Level originalLevel = Level.INFO;
    private ConfigurableApplicationContext context;

    @BeforeEach
    void rememberLoggingState() {
        originalLevel = root.getLevel();
        for (Iterator<Appender<ILoggingEvent>> it = root.iteratorForAppenders(); it.hasNext(); ) {
            originalAppenders.add(it.next());
        }
    }

    @AfterEach
    void restoreLoggingState() {
        MDC.clear();
        if (context != null) {
            context.close();
        }
        root.detachAndStopAllAppenders();
        originalAppenders.forEach(root::addAppender);
        root.setLevel(originalLevel);
    }

    @Test
    void productionWritesOneLineJsonWithMdcFields(CapturedOutput output) {
        context = start();

        assertThat(context.getEnvironment().getProperty("logging.structured.format.console"))
                .isEqualTo("ecs");
        String line = logLine(output, "dòng thử production");
        assertThat(line).startsWith("{").endsWith("}");
        JsonNode json = JSON.readTree(line);
        assertThat(json.path("message").asString()).isEqualTo("dòng thử production");
        assertThat(json.path("traceId").asString()).isEqualTo(TRACE_ID);
        assertThat(json.path("tenantId").asString()).isEqualTo(TENANT_ID);
        assertThat(json.path("userId").asString()).isEqualTo(USER_ID);
        assertThat(json.path("actor").asString()).isEqualTo("job:thu");
        assertThat(json.path("log").path("level").asString()).isEqualTo("INFO");
    }

    @Test
    void devWritesPlainTextWithTraceIdAndNoJson(CapturedOutput output) {
        context = start("dev");

        // Giá trị rỗng gỡ định dạng cấu trúc: Spring Boot không còn thấy một định dạng nào.
        assertThat(context.getEnvironment().getProperty("logging.structured.format.console"))
                .isEmpty();
        String line = logLine(output, "dòng thử dev");
        assertThat(line).doesNotStartWith("{");
        assertThat(line).contains("dòng thử dev").contains("[" + TRACE_ID + ",");
        assertThat(line).contains(" INFO ");
    }

    private ConfigurableApplicationContext start(String... profiles) {
        ConfigurableApplicationContext started = new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .profiles(profiles)
                .properties("spring.main.banner-mode=off")
                .run();
        MDC.put("traceId", TRACE_ID);
        MDC.put("tenantId", TENANT_ID);
        MDC.put("userId", USER_ID);
        MDC.put("actor", "job:thu");
        return started;
    }

    /** Dòng console chứa {@code message}, đúng một dòng. */
    private static String logLine(CapturedOutput output, String message) {
        LoggerFactory.getLogger(LoggingFormatTest.class).info(message);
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
